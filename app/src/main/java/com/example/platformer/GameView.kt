package com.example.platformer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.math.abs
import kotlin.math.sin

/**
 * Игровое поле: физика героя, столкновения, камера, ввод с тачскрина.
 */
@SuppressLint("ViewConstructor")
class GameView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {

    private val renderer = LevelRenderer()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    // --- герой (в пикселях) ---
    private var heroX = Level1.spawn.x * Level1.TILE + 8f
    private var heroY = Level1.spawn.y * Level1.TILE
    private val heroW = 32f
    private val heroH = 44f

    // --- физика ---
    private var vx = 0f
    private var vy = 0f
    private var onGround = false
    private val speed = 4.2f
    private val jump = -13.5f
    private val gravity = 0.55f

    // --- камера и время ---
    private var camX = 0f
    private var time = 0f
    private val collected = mutableSetOf<Int>()

    // --- ввод ---
    private var left = false
    private var right = false
    private var jumpPressed = false

    // --- поток ---
    private var running = false
    private var thread: Thread? = null

    init {
        holder.addCallback(this)
    }

    // ---------- SurfaceHolder ----------

    override fun surfaceCreated(h: SurfaceHolder) { startThread() }
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {}
    override fun surfaceDestroyed(h: SurfaceHolder) { stopThread() }

    /** Вызывается из Activity.onPause — останавливаем игровой поток. */
    fun onPauseGame() { stopThread() }

    /** Вызывается из Activity.onResume — запускаем заново. */
    fun onResumeGame() {
        if (holder.surface.isValid) startThread()
    }

    // ---------- ввод ----------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = e.getX(0)
                val y = e.getY(0)
                when {
                    y > height * 0.5f && x < width * 0.35f -> left = true
                    y > height * 0.5f && x > width * 0.65f -> right = true
                    else -> jumpPressed = true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                left = false
                right = false
                jumpPressed = false
            }
        }
        return true
    }

    // ---------- поток ----------

    private fun startThread() {
        if (running) return
        running = true
        thread = Thread {
            while (running) {
                update()
                val c = holder.lockCanvas()
                try {
                    draw(c)
                } finally {
                    holder.unlockCanvasAndPost(c)
                }
                try {
                    Thread.sleep(16)
                } catch (ex: InterruptedException) {
                    break
                }
            }
        }.also { it.start() }
    }

    private fun stopThread() {
        running = false
        thread?.interrupt()
        thread = null
    }

    // ---------- обновление ----------

    private fun update() {
        time += 0.016f

        // горизонтальное движение
        if (left) vx -= 0.6f
        if (right) vx += 0.6f
        vx = vx.coerceIn(-speed, speed)

        // прыжок
        if (jumpPressed && onGround) {
            vy = jump
            jumpPressed = false
        }

        // гравитация
        vy += gravity

        // движение по X
        var nx = heroX + vx
        if (hitsSolid(nx, heroY)) {
            nx = heroX
            vx = 0f
        }
        heroX = nx

        // движение по Y
        var ny = heroY + vy
        if (hitsSolid(heroX, ny)) {
            // приземлились: выравниваем по сетке тайлов
            ny = heroY - (heroY % Level1.TILE)
            vy = 0f
            onGround = true
        } else {
            onGround = false
            heroY = ny
        }
        heroY = ny

        // границы уровня
        heroX = heroX.coerceIn(0f, Level1.W * Level1.TILE - heroW)
        heroY = heroY.coerceIn(-200f, (Level1.H - 1) * Level1.TILE - heroH)

        // камера следует за героем
        val target = heroX - width / 2f
        camX += (target - camX) * 0.12f
        if (camX < 0f) camX = 0f
        camX = camX.coerceAtMost(maxOf(0f, Level1.W * Level1.TILE - width))

        // сбор монет
        val hx = heroX + heroW / 2f
        val hy = heroY + heroH / 2f
        Level1.coins.forEachIndexed { i, co ->
            val cx = co.first * Level1.TILE + Level1.TILE / 2f
            val cy = co.second * Level1.TILE + Level1.TILE / 2f
            if (abs(cx - hx) < 30 && abs(cy - hy) < 30) {
                collected.add(i)
            }
        }
    }

    /** Проверка пересечения героя с твёрдыми платформами. */
    private fun hitsSolid(x: Float, y: Float): Boolean {
        val t = Level1.TILE
        val l = x
        val r = x + heroW
        val top = y
        val bot = y + heroH
        for (s in Level1.solids) {
            val sl = s.x * t
            val sr = s.right * t
            val st = s.y * t
            val sb = s.bottom * t
            if (r > sl && l < sr && bot > st && top < sb) return true
        }
        return false
    }

    // ---------- отрисовка ----------

    private fun draw(c: Canvas) {
        renderer.draw(c, camX, 0f, collected, time)

        // герой
        paint.color = Color.parseColor("#42A5F5")
        c.drawRoundRect(
            heroX - camX, heroY,
            heroX - camX + heroW, heroY + heroH,
            8f, 8f, paint
        )

        // глаза — чтобы было видно, куда смотрит
        paint.color = Color.WHITE
        c.drawCircle(heroX - camX + 10f, heroY + 14f, 4f, paint)
        c.drawCircle(heroX - camX + 22f, heroY + 14f, 4f, paint)

        // HUD
        paint.color = Color.WHITE
        paint.textSize = 40f
        c.drawText("Монеты: ${collected.size} / ${Level1.coins.size}", 30f, 60f, paint)
    }
}
