package com.example.platformer

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * «Дальняя дорога» — платформер в стиле Денди, 8 бит.
 *
 * 18 уровней и три мира:
 *  Лето 1–5 (300...1200 м), зима 6–12, пустыня 13–18.
 *  Босс на 5, 12 и 18 уровнях: краб, снеговик, волк.
 *
 * На каждом уровне надо собрать 3 золотых слитка. Монет максимум 100.
 * Управление: ◀ ▶ движение, ▲ прыжок, ✦ выстрел. Подкат убран.
 * Лето: лучник, слизень, летун, колючка.
 * Зима: собака (срывается ближе 15 м), снеговик-стрелок, пингвин.
 * Пустыня: кактус на ногах, паук на нити, собака.
 * Босс: 5 попаданий. Краб — щупальца, снеговик — снежки, волк — сковородка.
 */
class GameView(context: Context) : View(context) {

    var onLevelDone: ((Int) -> Unit)? = null
    var onDeath: (() -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ui = Handler(Looper.getMainLooper())
    private val rnd = Random(7)

    private var w = 0f
    private var h = 0f
    private var groundY = 0f
    private var basis = 0f
    private var px = 1f              // размер пикселя Денди-сетки

    // ── физика ──
    private val gravity = 2400f
    private val jumpPower = 900f
    private val moveSpeed = 430f
    private val slideTime = 0.45f
    private val bulletSpeed = 1050f
    private val shootCooldown = 0.26f

    // ── герой ──
    private var hx = 0f
    private var hy = 0f
    private var hvx = 0f
    private var hvy = 0f
    private var heroW = 0f
    private var heroH = 0f
    private var onGround = false
    private var facing = 1
    private var sliding = false
    private var slideMs = 0f
    private var animT = 0f
    private var shootTimer = 0f
    private var invulnMs = 0f
    private var hp = 100f

    // ── мир ──
    private var camX = 0f
    private var levelW = 0f
    private var level = 1
    private var maxUnlocked = 1        // до какого уровня честно дошёл игрок
    private val totalLevels = 18
    private val summerEnd = 5
    private val winterEnd = 12
    private val desertEnd = 18
    private var plats = mutableListOf<Plat>()
    private var spikes = mutableListOf<Spike>()
    private var coins = mutableListOf<Coin>()
    private var ingots = mutableListOf<Coin>()      // золотые слитки
    private var ingotsGot = 0
    private var coinsGot = 0
    private var goalX = 0f
    private var levelMeters = 300f

    private var enemies = mutableListOf<Enemy>()
    private var heroBullets = mutableListOf<Bullet>()
    private var enemyBullets = mutableListOf<Bullet>()

    // ── босс ──
    private var bossMode = false
    private var boss: Boss? = null

    private var running = false
    private var won = false
    private var dead = false
    private var lastTick = 0L

    // ── кнопки ──
    private var btnLeft = RectF()
    private var btnRight = RectF()
    private var btnJump = RectF()
    private var btnShoot = RectF()
    private var btnSlide = RectF()
    private var holdLeft = false
    private var holdRight = false
    private var levelBtnRect = RectF()
    private var showLevels = false
    private var levelButtons = mutableListOf<RectF>()
    private var continueBtn = RectF()
    private val continueCost = 25
    private var usedContinue = false
    private var restartBtnRect = RectF()

    private class Plat(val x: Float, val y: Float, val w: Float, val h: Float)
    private class Spike(val x: Float, val y: Float, val w: Float)
    private class Coin(val x: Float, val y: Float, var taken: Boolean = false)
    private class Bullet(var x: Float, var y: Float, var vx: Float, var vy: Float, var fromHero: Boolean, var life: Float = 2.4f)

    private class Tentacle(var x: Float, var y: Float, var len: Float, var tipY: Float, var alive: Boolean)
    private class Boss(var x: Float, var y: Float) {
        var ww = 0f
        var hh = 0f
        var hits = 0
        var phase = 0f
        var legPhase = 0f
        var dir = 1
        var jumpVy = 0f
        var jumpCd = 1.2f
        var tentCd = 2.0f
        var tentacles = mutableListOf<Tentacle>()
        var hurtFlash = 0f
        var baseY = y
        var kind = 0               // 0 — краб, 1 — снеговик, 2 — волк
        var throwCd = 2.2f
        var throwWind = 0f
        var panSwing = 0f
        var charge2 = 0f
        var snowballs = mutableListOf<Tentacle>()
    }

    private class Enemy(
        var kind: Int,
        var x: Float,
        var y: Float,
        var ww: Float,
        var hh: Float,
        var minX: Float,
        var maxX: Float,
        var dir: Int = -1
    ) {
        var alive = true
        var hp = when (kind) {
            KIND_SLIME -> 2; KIND_FLYER -> 1; KIND_ROLLER -> 3
            KIND_DOG -> 1; KIND_SNOWMAN_E -> 2; KIND_PENGUIN -> 3
            KIND_CACTUS -> 3; KIND_SPIDER -> 1
            else -> 2
        }
        var charge = 0f          // собака: разгон
        var windUp = 0f          // замах/анимация
        var cd = 0f
        var phase = 0f
        var baseY = y
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (running) step()
            ui.postDelayed(this, 16L)
        }
    }

    // ── сохранение прогресса ──
    private val prefs: SharedPreferences =
        context.getSharedPreferences("dalnyaya_doroga", Context.MODE_PRIVATE)

    private fun loadProgress() {
        maxUnlocked = prefs.getInt("maxUnlocked", 1).coerceIn(1, totalLevels)
        coinsGot = prefs.getInt("coins", 0).coerceIn(0, 100)
    }

    private fun saveProgress() {
        prefs.edit()
            .putInt("maxUnlocked", maxUnlocked)
            .putInt("coins", coinsGot)
            .apply()
    }

    init {
        loadProgress()
        isFocusable = true
        level = maxUnlocked
        ui.post(ticker)
    }

    override fun onSizeChanged(nw: Int, nh: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(nw, nh, oldw, oldh)
        w = nw.toFloat()
        h = nh.toFloat()
        groundY = h * 0.78f
        basis = min(w, h)
        px = max(2f, basis / 96f)      // крупный «пиксель» Денди
        if (plats.isEmpty()) reset(level) else buildButtons()
    }

    override fun onDetachedFromWindow() {
        ui.removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    fun restart() = reset(level)

    fun setLevel(n: Int) {
        level = n.coerceIn(1, totalLevels)
        usedContinue = false          // переход на уровень — без списаний
        reset(level)
    }

    // ─────────────────────── построение уровня ───────────────────────
    private fun reset(lvl: Int) {
        won = false
        dead = false
        ingotsGot = 0
        usedContinue = false          // новая попытка — продолжение снова доступно
        camX = 0f
        animT = 0f
        shootTimer = 0f
        invulnMs = 0f
        hp = 100f
        sliding = false
        slideMs = 0f
        bossMode = false
        boss = null

        heroW = px * 8f
        heroH = px * 11f
        hx = px * 4f
        hy = groundY - heroH
        hvx = 0f
        hvy = 0f
        onGround = true
        facing = 1

        plats.clear(); spikes.clear(); coins.clear(); ingots.clear()
        enemies.clear(); heroBullets.clear(); enemyBullets.clear()

        levelMeters = when (lvl) {
            1 -> 300f; 2 -> 500f; 3 -> 800f; 4 -> 1000f
            5 -> 1200f
            6 -> 350f; 7 -> 550f; 8 -> 800f; 9 -> 1000f; 10 -> 1200f; 11 -> 1400f
            12 -> 1500f
            13 -> 400f; 14 -> 650f; 15 -> 900f; 16 -> 1100f; 17 -> 1350f
            else -> 1600f
        }
        // 1 метр ≈ 2.2 * px, чтобы 300 м давали ощутимый путь
        levelW = levelMeters * px * 2.2f

        if (lvl == 5 || lvl == 12 || lvl == 18) {
            buildBossLevel()
        } else {
            buildRunLevel(lvl)
        }

        buildButtons()
        running = true
        lastTick = System.nanoTime()
        invalidate()
    }

    // 0 — лето, 1 — зима, 2 — пустыня
    private fun worldOf(lvl: Int): Int = when {
        lvl <= summerEnd -> 0
        lvl <= winterEnd -> 1
        else -> 2
    }

    private fun buildRunLevel(lvl: Int) {
        goalX = levelW - px * 20f
        plats.add(Plat(-w, groundY, levelW + w * 2f, h - groundY + 200f))

        val steps = 14 + lvl * 3
        for (i in 1..steps) {
            val fx = i.toFloat() / (steps + 1)
            val fy = 0.42f + (i % 3) * 0.09f
            val pw = levelW * 0.035f
            val pl = levelW * fx
            plats.add(Plat(pl, h * fy, pw, px * 2f))
            if (i % 2 == 0) {
                coins.add(Coin(pl + pw / 2f, h * fy - px * 5f))
            }
        }

        // шипы
        val spikeCount = 5 + lvl * 2
        for (i in 1..spikeCount) {
            val fx = i.toFloat() / (spikeCount + 1)
            spikes.add(Spike(levelW * fx, groundY - px * 3f, levelW * 0.020f))
        }

        // монеты: всего на уровне не больше 100
        val coinRows = 10 + lvl * 2
        for (i in 0 until coinRows) {
            val fx = 0.05f + i * (0.9f / coinRows)
            val cy = h * (0.34f + (i % 3) * 0.08f)
            for (k in 0 until 4) {
                coins.add(Coin(levelW * fx + k * px * 6f, cy))
            }
        }

        // три золотых слитка в разных местах
        val spots = when (lvl) {
            1 -> listOf(0.18f to 0.40f, 0.52f to 0.62f, 0.86f to 0.44f)
            2 -> listOf(0.12f to 0.36f, 0.46f to 0.58f, 0.90f to 0.40f)
            3 -> listOf(0.22f to 0.44f, 0.58f to 0.36f, 0.83f to 0.60f)
            else -> listOf(0.15f to 0.52f, 0.49f to 0.38f, 0.88f to 0.56f)
        }
        for ((fx, fy) in spots) ingots.add(Coin(levelW * fx, h * fy))

        // враги: набор зависит от мира
        val count = 5 + (lvl - 1)
        val world = worldOf(lvl)
        for (i in 0 until count) {
            val fx = 0.15f + i * (0.7f / count)
            val kind = when (world) {
                // зима: собака, снеговик-стрелок, пингвин
                1 -> when (i % 3) {
                    0 -> KIND_DOG
                    1 -> KIND_SNOWMAN_E
                    else -> KIND_PENGUIN
                }
                // пустыня: кактус на ногах, змея, волк, паук (пока кактус и паук)
                2 -> when (i % 3) {
                    0 -> KIND_CACTUS
                    1 -> KIND_SPIDER
                    else -> KIND_DOG
                }
                else -> when (i % 4) {
                    0 -> KIND_ARCHER
                    1 -> KIND_SLIME
                    2 -> KIND_FLYER
                    else -> KIND_ROLLER
                }
            }
            val ew = px * 9f
            val eh = px * 10f
            val ex = levelW * fx
            val ey = if (kind == KIND_FLYER) h * 0.34f else groundY - eh
            enemies.add(Enemy(kind, ex, ey, ew, eh, ex - levelW * 0.04f, ex + levelW * 0.04f))
        }
    }

    private fun buildBossLevel() {
        // последний участок пути и мост с боссом
        val bridgeLen = w * 1.08f          // «мост» около 45 см на экране
        goalX = levelW - px * 12f
        plats.add(Plat(-w, groundY, goalX, h - groundY + 200f))

        // дорога к мосту: платформы и враги
        val steps = 18
        for (i in 1..steps) {
            val fx = i.toFloat() / (steps + 1)
            val fy = 0.42f + (i % 3) * 0.09f
            val pw = levelW * 0.030f
            val pl = goalX * fx
            plats.add(Plat(pl, h * fy, pw, px * 2f))
            if (i % 2 == 0) coins.add(Coin(pl + pw / 2f, h * fy - px * 5f))
        }
        for (i in 0 until 12) {
            val fx = 0.06f + i * (0.86f / 12)
            val cy = h * (0.34f + (i % 3) * 0.08f)
            for (k in 0 until 4) coins.add(Coin(goalX * fx + k * px * 6f, cy))
        }
        for ((fx, fy) in listOf(0.25f to 0.40f, 0.60f to 0.56f, 0.88f to 0.38f)) {
            ingots.add(Coin(goalX * fx, h * fy))
        }

        for (i in 0 until 10) {
            val fx = 0.12f + i * 0.08f
            val kind = when (i % 4) {
                0 -> KIND_ARCHER
                1 -> KIND_SLIME
                2 -> KIND_FLYER
                else -> KIND_ROLLER
            }
            val ew = px * 9f
            val eh = px * 10f
            val ex = goalX * fx
            val ey = if (kind == KIND_FLYER) h * 0.34f else groundY - eh
            enemies.add(Enemy(kind, ex, ey, ew, eh, ex - goalX * 0.03f, ex + goalX * 0.03f))
        }

        // сам мост: узкий участок, с которого не сойти
        bridgeStart = goalX
        bridgeEnd = goalX + bridgeLen
        bridgeLenKeep = bridgeLen
    }

    private var bridgeStart = 0f
    private var bridgeEnd = 0f
    private var bridgeLenKeep = 0f

    // ─────────────────────── шаг ───────────────────────
    private fun step() {
        val now = System.nanoTime()
        val dt = ((now - lastTick) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastTick = now
        animT += dt
        if (invulnMs > 0f) invulnMs -= dt * 1000f
        if (shootTimer > 0f) shootTimer -= dt

        if (won) { invalidate(); return }

        // на мосту включается битва с боссом — но только если собраны 3 слитка
        if (!bossMode && !won && level == totalLevels && hx >= bridgeStart - px * 4f) {
            if (ingotsGot >= 3) {
                startBoss()
            } else {
                // мост закрыт: не пускаем дальше
                hx = bridgeStart - heroW - px * 2f
                hvx = 0f
            }
        }

        // движение
        var dir = 0
        if (holdLeft) dir -= 1
        if (holdRight) dir += 1
        if (dir != 0) facing = dir
        hvx = dir * (if (sliding) moveSpeed * 1.8f else moveSpeed)

        if (sliding) {
            slideMs -= dt * 1000f
            if (slideMs <= 0f) sliding = false
        }

        hvy += gravity * dt
        hx += hvx * dt
        val oldBottom = hy + heroH
        hy += hvy * dt

        // на мосту двигаться можно только внутри
        if (bossMode) {
            hx = hx.coerceIn(bridgeStart + px, bridgeEnd - heroW - px)
        } else {
            hx = hx.coerceIn(0f, levelW - heroW)
        }

        var rect = RectF(hx, hy, hx + heroW, hy + heroH)
        onGround = false
        for (p in plats) {
            val pr = RectF(p.x, p.y, p.x + p.w, p.y + p.h)
            if (!RectF.intersects(rect, pr)) continue
            if (oldBottom <= pr.top + 8f && hvy >= 0f) {
                hy = pr.top - heroH
                hvy = 0f
                onGround = true
            } else if (hvy < 0f) {
                hy = pr.bottom
                hvy = 0f
            } else if (hx + heroW / 2f < pr.centerX()) {
                hx = pr.left - heroW
            } else {
                hx = pr.right
            }
            rect = RectF(hx, hy, hx + heroW, hy + heroH)
        }

        // мост держит героя на своей высоте
        if (bossMode) {
            val floor = groundY
            if (hy + heroH > floor) {
                hy = floor - heroH
                hvy = 0f
                onGround = true
            }
        }

        if (hy > h + heroH * 3f) { die(); return }

        for (s in spikes) {
            val sr = RectF(s.x, s.y, s.x + s.w, groundY)
            if (RectF.intersects(rect, sr) && !sliding) { hurt(20f); break }
        }

        if (bossMode) updateBoss(dt, rect) else updateEnemies(dt, rect)
        updateBullets(dt)
        updatePickups(rect)

        camX += ((hx - w * 0.35f).coerceIn(0f, max(0f, levelW - w)) - camX) * 0.15f

        if (!bossMode && hx + heroW >= goalX) {
            // до финиша пускают только с тремя слитками
            if (ingotsGot >= 3) {
                won = true
                running = false
                if (level + 1 > maxUnlocked) {
                    maxUnlocked = (level + 1).coerceAtMost(totalLevels)
                    saveProgress()
                }
                onLevelDone?.invoke(level)
            } else {
                hx = goalX - heroW - px * 2f
            }
        }

        invalidate()
    }

    private fun startBoss() {
        bossMode = true
        val b = Boss(bridgeEnd - px * 26f, groundY - px * 16f)
        b.kind = when {
            level == 12 -> 1      // снеговик
            level == 18 -> 2      // волк
            else -> 0             // краб
        }
        b.ww = if (b.kind == 1) px * 15f else px * 18f
        b.hh = if (b.kind == 1) px * 20f else px * 16f
        b.baseY = groundY - b.hh
        b.y = b.baseY
        boss = b
    }

    private fun updateBoss(dt: Float, heroRect: RectF) {
        val b = boss ?: return
        b.phase += dt
        b.legPhase += dt * 6f
        if (b.hurtFlash > 0f) b.hurtFlash -= dt

        // ходит лапами влево-вправо, иногда прыгает
        b.x += b.dir * px * 0.55f
        if (b.x < bridgeStart + px * 8f) { b.x = bridgeStart + px * 8f; b.dir = 1 }
        if (b.x > bridgeEnd - b.ww - px * 2f) { b.x = bridgeEnd - b.ww - px * 2f; b.dir = -1 }

        b.jumpCd -= dt
        if (b.jumpCd <= 0f && b.y >= b.baseY - 1f) {
            b.jumpCd = 1.6f + rnd.nextFloat() * 0.8f
            b.jumpVy = -jumpPower * 0.75f
        }
        if (b.jumpVy != 0f || b.y < b.baseY - 1f) {
            b.jumpVy += gravity * dt
            b.y += b.jumpVy * dt
            if (b.y >= b.baseY) { b.y = b.baseY; b.jumpVy = 0f }
        }

        // ── волк: носится по мосту со сковородкой ──
        if (b.kind == 2) {
            b.throwCd -= dt
            if (b.panSwing > 0f) b.panSwing -= dt
            // разгон в сторону героя
            val toward = if (hx + heroW / 2f > b.x + b.ww / 2f) 1 else -1
            b.dir = toward
            b.x += b.dir * px * (0.75f + b.charge2 * 1.1f)
            b.charge2 = min(1f, b.charge2 + dt * 0.45f)
            if (b.x < bridgeStart + px * 6f) { b.x = bridgeStart + px * 6f; b.dir = 1 }
            if (b.x > bridgeEnd - b.ww - px * 2f) { b.x = bridgeEnd - b.ww - px * 2f; b.dir = -1 }

            // удар сковородкой вблизи
            val dx = abs((hx + heroW / 2f) - (b.x + b.ww / 2f))
            if (dx < px * 22f && b.throwCd <= 0f) {
                b.throwCd = 2.4f
                b.panSwing = 0.5f
            }
            if (b.panSwing > 0.42f) {
                // удар попадает в момент замаха
                val hitBox = RectF(
                    b.x - px * 12f + (if (b.dir > 0) b.ww else 0f),
                    b.y + b.hh * 0.25f,
                    b.x + b.ww + px * 12f - (if (b.dir > 0) 0f else b.ww),
                    b.y + b.hh * 0.85f
                )
                if (RectF.intersects(heroRect, hitBox)) hurt(20f)
            }
        }

        // ── снеговик: прыгает, кидает снежки по дуге ──
        if (b.kind == 1) {
            b.throwCd -= dt
            if (b.throwWind > 0f) b.throwWind -= dt
            if (b.throwCd <= 0f && b.throwWind <= 0f) {
                b.throwCd = 1.9f + rnd.nextFloat() * 0.7f
                b.throwWind = 0.45f
            }
            // момент броска: замах кончился
            if (b.throwWind <= 0f && b.snowballs.isEmpty() || (b.throwWind < 0f && b.throwWind > -0.02f)) {
                val dx = (hx + heroW / 2f) - (b.x + b.ww / 2f)
                val dy = (hy + heroH / 2f) - (b.y + b.hh * 0.25f)
                val len = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                // снежок летит в героя с упреждением
                enemyBullets.add(
                    Bullet(b.x + b.ww * 0.85f, b.y + b.hh * 0.22f,
                        dx / len * bulletSpeed * 0.42f,
                        dy / len * bulletSpeed * 0.42f, false)
                )
                b.throwWind = -0.03f
            }
            if (b.throwWind < -0.02f && b.throwWind > -0.06f) b.throwWind = 0f
        }

        // щупальца с потолка: пытаются поймать игрока
        b.tentCd -= dt
        if (b.kind == 0 && b.tentCd <= 0f) {
            b.tentCd = 1.8f + rnd.nextFloat() * 0.9f
            val tx = hx + heroW / 2f + (rnd.nextFloat() - 0.5f) * px * 10f
            b.tentacles.add(Tentacle(tx, -px * 2f, 0f, groundY, true))
        }
        val it = b.tentacles.iterator()
        while (it.hasNext()) {
            val t = it.next()
            t.len += px * 26f * dt
            t.y = -px * 2f
            val tip = t.y + t.len
            // поймала героя?
            val tr = RectF(t.x - px * 2f, tip - px * 3f, t.x + px * 2f, tip + px)
            if (RectF.intersects(heroRect, tr)) {
                hurt(15f)
                it.remove()
                continue
            }
            if (tip > groundY) it.remove()
        }

        // контакт с телом краба
        val br = RectF(b.x, b.y, b.x + b.ww, b.y + b.hh)
        if (RectF.intersects(heroRect, br)) hurt(15f)
    }

    private fun updatePickups(rect: RectF) {
        val r = px * 3f
        for (c in coins) {
            if (c.taken) continue
            if (RectF.intersects(rect, RectF(c.x - r, c.y - r, c.x + r, c.y + r))) {
                c.taken = true
                if (coinsGot < 100) coinsGot++
            }
        }
        for (g in ingots) {
            if (g.taken) continue
            if (RectF.intersects(rect, RectF(g.x - r * 1.6f, g.y - r, g.x + r * 1.6f, g.y + r))) {
                g.taken = true
                ingotsGot++
            }
        }
    }

    private fun updateEnemies(dt: Float, heroRect: RectF) {
        for (e in enemies) {
            if (!e.alive) continue
            when (e.kind) {
                KIND_ARCHER -> {
                    e.x += e.dir * px * 0.35f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 1.7f
                        val dx = (hx + heroW / 2f) - (e.x + e.ww / 2f)
                        val dy = (hy + heroH / 2f) - (e.y + e.hh / 2f)
                        val len = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                        enemyBullets.add(Bullet(e.x + e.ww / 2f, e.y + e.hh * 0.3f,
                            dx / len * bulletSpeed * 0.5f, dy / len * bulletSpeed * 0.5f, false))
                    }
                }
                KIND_SLIME -> {
                    e.x += e.dir * px * 0.18f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 2.2f
                        val cx = e.x + e.ww / 2f
                        val cy = e.y + e.hh * 0.2f
                        enemyBullets.add(Bullet(cx, cy, 0f, -bulletSpeed * 0.55f, false))
                        enemyBullets.add(Bullet(cx, cy, -bulletSpeed * 0.42f, -bulletSpeed * 0.45f, false))
                        enemyBullets.add(Bullet(cx, cy, bulletSpeed * 0.42f, -bulletSpeed * 0.45f, false))
                    }
                }
                KIND_FLYER -> {
                    e.phase += dt
                    e.x += e.dir * px * 0.55f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY + sin(e.phase * 2.4f) * px * 5f
                }
                KIND_ROLLER -> {
                    e.x += e.dir * px * 0.85f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                }

                KIND_DOG -> {
                    // сидит, пока герой дальше 15 м; ближе — срывается и бежит на него
                    val dist = abs((hx + heroW / 2f) - (e.x + e.ww / 2f))
                    val near = px * 2.2f * 15f          // 15 м в пикселях
                    if (dist < near) {
                        e.charge = min(1f, e.charge + dt * 1.6f)
                        val toHero = if (hx > e.x) 1 else -1
                        e.dir = toHero
                        e.x += e.dir * px * (1.15f + e.charge * 0.9f)
                        e.windUp += dt * 14f
                        // не выбегает со своего участка
                        e.x = e.x.coerceIn(e.minX - px * 6f, e.maxX + px * 6f)
                    } else {
                        e.charge = max(0f, e.charge - dt * 2f)
                        e.windUp = 0f
                    }
                }

                KIND_SNOWMAN_E -> {
                    // стоит и кидает снежки по дуге
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 1.9f
                        e.windUp = 0.35f
                        val dx = (hx + heroW / 2f) - (e.x + e.ww / 2f)
                        val dy = (hy + heroH / 2f) - (e.y + e.hh * 0.3f)
                        val len = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                        enemyBullets.add(
                            Bullet(e.x + e.ww / 2f, e.y + e.hh * 0.3f,
                                dx / len * bulletSpeed * 0.45f,
                                dy / len * bulletSpeed * 0.45f, false)
                        )
                    }
                    if (e.windUp > 0f) e.windUp -= dt
                }

                KIND_PENGUIN -> {
                    // ходит, потом катится быстрее остальных
                    e.phase += dt
                    val rolling = (e.phase % 3.2f) > 1.2f
                    val sp = if (rolling) px * 1.5f else px * 0.45f
                    e.x += e.dir * sp
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                }

                KIND_CACTUS -> {
                    e.x += e.dir * px * 0.30f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                }

                KIND_SPIDER -> {
                    // висит на паутине, качается
                    e.phase += dt
                    e.y = e.baseY + sin(e.phase * 2.2f) * px * 4f
                    e.x += e.dir * px * 0.28f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                }
            }
            val er = RectF(e.x, e.y, e.x + e.ww, e.y + e.hh)
            if (RectF.intersects(heroRect, er)) {
                if (hvy > 0f && hy + heroH - hvy * 0.02f <= e.y + px * 2f) {
                    e.hp--
                    hvy = -jumpPower * 0.7f
                    if (e.hp <= 0) e.alive = false
                } else {
                    hurt(
                        when (e.kind) {
                            KIND_ROLLER, KIND_PENGUIN -> 25f
                            KIND_DOG, KIND_SPIDER -> 12f
                            KIND_CACTUS -> 20f
                            else -> 18f
                        }
                    )
                }
            }
        }
    }

    private fun updateBullets(dt: Float) {
        val it1 = heroBullets.iterator()
        while (it1.hasNext()) {
            val b = it1.next()
            b.x += b.vx * dt
            b.y += b.vy * dt
            b.life -= dt
            var hit = false

            if (bossMode) {
                val bs = boss
                if (bs != null && b.x > bs.x && b.x < bs.x + bs.ww && b.y > bs.y && b.y < bs.y + bs.hh) {
                    bs.hits++
                    bs.hurtFlash = 0.3f
                    hit = true
                    if (bs.hits >= 5) {
                        won = true
                        running = false
                        if (level + 1 > maxUnlocked) {
                    maxUnlocked = (level + 1).coerceAtMost(totalLevels)
                    saveProgress()
                }
                onLevelDone?.invoke(level)
                    }
                }
            } else {
                for (e in enemies) {
                    if (!e.alive) continue
                    if (b.x > e.x && b.x < e.x + e.ww && b.y > e.y && b.y < e.y + e.hh) {
                        e.hp--
                        if (e.hp <= 0) e.alive = false
                        hit = true
                        break
                    }
                }
            }
            if (hit || b.life <= 0f) it1.remove()
        }

        val it2 = enemyBullets.iterator()
        while (it2.hasNext()) {
            val b = it2.next()
            b.x += b.vx * dt
            b.y += b.vy * dt
            b.vy += gravity * 0.35f * dt
            b.life -= dt
            val hitHero = b.x > hx && b.x < hx + heroW && b.y > hy && b.y < hy + heroH
            if (hitHero) {
                hurt(if (b.vx == 0f) 12f else 15f)
                it2.remove()
            } else if (b.life <= 0f || b.y > h) {
                it2.remove()
            }
        }
    }

    private fun hurt(amount: Float) {
        if (invulnMs > 0f) return
        hp -= amount
        invulnMs = 700f
        if (hp <= 0f) { hp = 0f; die() }
    }

    private fun die() {
        if (dead) return
        dead = true
        running = false
        onDeath?.invoke()
        invalidate()
    }

    private fun shoot() {
        if (shootTimer > 0f) return
        shootTimer = shootCooldown
        val bx = if (facing > 0) hx + heroW else hx
        val by = hy + heroH * 0.45f
        heroBullets.add(Bullet(bx, by, facing * bulletSpeed, 0f, true))
    }

    // ─────────────────────── ввод ───────────────────────
    private fun buildButtons() {
        if (w <= 0f) return
        val b = if (basis > 0f) basis else min(w, h)
        val m = b * 0.030f
        val size = b * 0.150f
        val y = h - size - b * 0.045f
        btnLeft = RectF(m, y, m + size, y + size)
        btnRight = RectF(m + size + m * 0.6f, y, m + size * 2f + m * 0.6f, y + size)
        // ▲ прыжок справа, ✦ стрельба слева от него — в одном ряду, крупно
        btnJump = RectF(w - m - size, y - size * 1.15f, w - m, y - size * 0.15f)
        btnShoot = RectF(w - m - size * 2f - m * 0.6f, y - size * 1.15f, w - m - size - m * 0.6f, y - size * 0.15f)
        // подкат убран — кнопки нет
        btnSlide = RectF()
    }

    private fun inRect(r: RectF, x: Float, y: Float) = r.contains(x, y)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (btnLeft.width() == 0f) buildButtons()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // меню уровней открыто
                if (showLevels) {
                    for (i in levelButtons.indices) {
                        if (levelButtons[i].contains(event.x, event.y)) {
                            // перейти можно только на открытый уровень
                            if (i + 1 <= maxUnlocked) {
                                showLevels = false
                                setLevel(i + 1)
                            }
                            return true
                        }
                    }
                    showLevels = false
                    return true
                }
                if (dead) {
                    if (continueBtn.width() > 0f && continueBtn.contains(event.x, event.y)) {
                        // продолжить за 25 монет — только после проигрыша
                        if (!usedContinue && coinsGot >= continueCost) {
                            coinsGot -= continueCost
                            usedContinue = true
                            hp = 100f
                            dead = false
                            running = true
                            invulnMs = 1500f
                            lastTick = System.nanoTime()
                            saveProgress()
                        }
                        return true
                    }
                    if (restartBtnRect.width() > 0f && restartBtnRect.contains(event.x, event.y)) {
                        reset(level)
                        return true
                    }
                    // стрелки внизу слева — меню уровней
                    if (inRect(btnLeft, event.x, event.y) || inRect(btnRight, event.x, event.y)) {
                        showLevels = true
                        return true
                    }
                    reset(level)
                    return true
                }
                if (won) {
                    if (tapWinButtons(event.x, event.y)) return true
                    reset(level)
                    return true
                }
                // кнопка «УРОВНИ» в HUD
                if (levelBtnRect.contains(event.x, event.y)) {
                    showLevels = true
                    return true
                }
                if (inRect(btnLeft, event.x, event.y)) holdLeft = true
                else if (inRect(btnRight, event.x, event.y)) holdRight = true
                else if (inRect(btnJump, event.x, event.y)) {
                    if (onGround) { hvy = -jumpPower; onGround = false }
                } else if (inRect(btnShoot, event.x, event.y)) shoot()
                else if (inRect(btnSlide, event.x, event.y)) {
                    if (onGround && !sliding) { sliding = true; slideMs = slideTime * 1000f }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                holdLeft = inRect(btnLeft, event.x, event.y)
                holdRight = inRect(btnRight, event.x, event.y)
            }
            else -> { holdLeft = false; holdRight = false }
        }
        return true
    }

    // ─────────────────────── отрисовка (стиль Денди) ───────────────────────
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (w <= 0f) return
        drawSky(c)
        c.save()
        c.translate(-camX, 0f)
        drawGround(c)
        drawPlatforms(c)
        drawSpikes(c)
        drawPickups(c)
        if (bossMode) drawBoss(c) else drawEnemies(c)
        drawGoal(c)
        drawBullets(c)
        drawHero(c)
        c.restore()
        drawHud(c)
        drawButtons(c)
        if (dead) drawDead(c)
        if (won) drawWin(c)
        if (showLevels) drawLevelSelect(c)
    }

    // 8-битная палитра
    private val cSky = 0xFF5C94FC.toInt()
    private val cSkyLow = 0xFF88C0FC.toInt()
    private val cGround = 0xFFC84C0C.toInt()
    private val cGrass = 0xFF00A800.toInt()
    private val cBrick = 0xFFB53120.toInt()
    private val cGold = 0xFFFCD800.toInt()
    private val C_BLACK = 0xFF000000.toInt()


    // ── снегопад: точки, падающие вниз, рисуются в экранных координатах ──
    private data class Flake(var x: Float, var y: Float, var sp: Float, var sz: Float, var drift: Float)
    private val flakes = mutableListOf<Flake>()

    private fun initFlakes() {
        flakes.clear()
        for (i in 0 until 70) {
            flakes.add(
                Flake(
                    x = rnd.nextFloat() * w,
                    y = rnd.nextFloat() * h,
                    sp = 0.4f + rnd.nextFloat() * 0.9f,
                    sz = px * (0.6f + rnd.nextFloat() * 1.1f),
                    drift = (rnd.nextFloat() - 0.5f) * 0.35f
                )
            )
        }
    }

    private fun drawSnowfall(c: Canvas) {
        if (flakes.isEmpty() && w > 0f) initFlakes()
        paint.color = 0xFFFFFFFF.toInt()
        for (f in flakes) {
            if (f.y > h) { f.y = -px * 2f; f.x = rnd.nextFloat() * w }
            f.y += f.sp * px * 2.2f
            f.x += f.drift * px
            if (f.x < 0f) f.x += w
            if (f.x > w) f.x -= w
            c.drawRect(f.x, f.y, f.x + f.sz, f.y + f.sz, paint)
        }
    }

    private val cWinterSky = 0xFF8EA9C8.toInt()
    private val cWinterLow = 0xFFD6E2F0.toInt()

    private fun drawSky(c: Canvas) {
        val bands = 6
        val world = worldOf(level)
        val winter = world == 1
        val desert = world == 2
        for (i in 0 until bands) {
            paint.color = when {
                winter && i < bands / 2 -> cWinterSky
                winter -> cWinterLow
                desert && i < bands / 2 -> 0xFFF2C57C.toInt()
                desert -> 0xFFFFE3AE.toInt()
                i < bands / 2 -> cSky
                else -> cSkyLow
            }
            c.drawRect(0f, h * i / bands, w, h * (i + 1) / bands, paint)
        }
        if (desert) {
            // солнце
            paint.color = 0xFFFFF3B0.toInt()
            c.drawRect(w * 0.72f, h * 0.08f, w * 0.86f, h * 0.08f + w * 0.14f, paint)
            // дюны на горизонте
            paint.color = 0xFFE0A85C.toInt()
            val base = groundY - px * 6f
            for (i in 0 until 5) {
                val dx = ((i * 340f - camX * 0.3f) % (w + 500f)) - 250f
                c.drawRect(dx, base + (i % 2) * px * 2f, dx + px * 34f, groundY, paint)
                c.drawRect(dx + px * 8f, base - px * 3f + (i % 2) * px * 2f, dx + px * 26f, groundY, paint)
            }
        }
        if (winter) drawSnowfall(c)
        // облака-блоки
        if (desert) return
        paint.color = Color.WHITE
        for (i in 0 until 6) {
            val cx = ((i * 220f - camX * 0.2f) % (w + 300f)) - 150f
            val cy = h * (0.10f + (i % 3) * 0.06f)
            c.drawRect(cx, cy, cx + px * 10f, cy + px * 4f, paint)
            c.drawRect(cx + px * 3f, cy - px * 3f, cx + px * 7f, cy, paint)
        }
    }

    private fun drawGround(c: Canvas) {
        val world = worldOf(level)
        val snow = world == 1
        val sand = world == 2
        // чёрная обводка по верхнему краю земли
        paint.color = 0xFF000000.toInt()
        c.drawRect(-w, groundY - px * 1.2f, levelW + w, groundY + px * 3.6f, paint)
        paint.color = when {
            snow -> 0xFF9FB3C8.toInt()
            sand -> 0xFFD9A65C.toInt()
            else -> cGround
        }
        c.drawRect(-w, groundY, levelW + w, h + 200f, paint)
        paint.color = when {
            snow -> 0xFFFFFFFF.toInt()
            sand -> 0xFFF3D9A4.toInt()
            else -> cGrass
        }
        c.drawRect(-w, groundY, levelW + w, groundY + px * 3f, paint)
        // кирпичи / полосы песка
        paint.color = when {
            snow -> 0xFFB8CBDD.toInt()
            sand -> 0xFFC08F48.toInt()
            else -> 0xFF8B3A0C.toInt()
        }
        var gx = -w
        while (gx < levelW + w) {
            c.drawRect(gx, groundY + px * 3f, gx + px * 8f, groundY + px * 4f, paint)
            gx += px * 12f
        }
    }

    private fun drawPlatforms(c: Canvas) {
        for (p in plats) {
            if (p.h > h * 0.3f) continue
            // чёрная обводка
            paint.color = 0xFF000000.toInt()
            c.drawRect(p.x - px * 0.9f, p.y - px * 0.9f, p.x + p.w + px * 0.9f, p.y + p.h + px * 0.9f, paint)
            val snowP = worldOf(level) == 1
            paint.color = if (snowP) 0xFF8FA6BC.toInt() else cBrick
            c.drawRect(p.x, p.y, p.x + p.w, p.y + p.h, paint)
            paint.color = if (snowP) Color.WHITE else 0xFFFCBCB0.toInt()
            c.drawRect(p.x, p.y, p.x + p.w, p.y + px * 0.6f, paint)
            paint.color = if (snowP) 0xFF6E8299.toInt() else 0xFF7A1F10.toInt()
            var bx = p.x
            while (bx < p.x + p.w) {
                c.drawRect(bx, p.y + p.h * 0.5f, bx + p.w * 0.28f, p.y + p.h, paint)
                bx += p.w * 0.52f
            }
        }
    }

    private fun drawSpikes(c: Canvas) {
        for (s in spikes) {
            val n = max(2, (s.w / (px * 4f)).toInt())
            val step = s.w / n
            for (i in 0 until n) {
                val x0 = s.x + i * step
                // контур
                paint.color = 0xFF000000.toInt()
                val out = Path()
                out.moveTo(x0 - px * 1.4f, groundY + px * 0.4f)
                out.lineTo(x0 + step / 2f, s.y - px * 1.6f)
                out.lineTo(x0 + step + px * 1.4f, groundY + px * 0.4f)
                out.close()
                c.drawPath(out, paint)
                // сам шип
                paint.color = 0xFFD8D8D8.toInt()
                val path = Path()
                path.moveTo(x0, groundY)
                path.lineTo(x0 + step / 2f, s.y)
                path.lineTo(x0 + step, groundY)
                path.close()
                c.drawPath(path, paint)
            }
        }
    }

    private fun drawPickups(c: Canvas) {
        // монеты
        for (coin in coins) {
            if (coin.taken) continue
            val r = px * 3f
            paint.color = cGold
            c.drawRect(coin.x - r, coin.y - r, coin.x + r, coin.y + r, paint)
            paint.color = 0xFFFFF8B0.toInt()
            c.drawRect(coin.x - r * 0.4f, coin.y - r * 0.4f, coin.x + r * 0.4f, coin.y + r * 0.4f, paint)
        }
        // золотые слитки
        for (g in ingots) {
            if (g.taken) continue
            val gw = px * 7f
            val gh = px * 4f
            paint.color = 0xFFE8A000.toInt()
            c.drawRect(g.x - gw / 2f, g.y - gh / 2f, g.x + gw / 2f, g.y + gh / 2f, paint)
            paint.color = 0xFFFFE870.toInt()
            c.drawRect(g.x - gw / 2f, g.y - gh / 2f, g.x + gw / 2f, g.y - gh / 6f, paint)
            paint.color = 0xFF9A6A00.toInt()
            c.drawRect(g.x - gw / 2f, g.y + gh / 3f, g.x + gw / 2f, g.y + gh / 2f, paint)
        }
    }

    private fun drawEnemies(c: Canvas) {
        for (e in enemies) {
            if (!e.alive) continue
            when (e.kind) {
                KIND_ARCHER -> {
                    paint.color = C_BLACK
                    c.drawRect(e.x - px * 0.8f, e.y - px * 0.8f, e.x + e.ww + px * 0.8f, e.y + e.hh + px * 0.8f, paint)
                    paint.color = 0xFF8D6E63.toInt()
                    c.drawRect(e.x, e.y + e.hh * 0.35f, e.x + e.ww, e.y + e.hh, paint)
                    paint.color = 0xFFFFCC80.toInt()
                    c.drawRect(e.x + e.ww * 0.15f, e.y, e.x + e.ww * 0.85f, e.y + e.hh * 0.35f, paint)
                    paint.color = 0xFFFF5252.toInt()
                    c.drawRect(e.x + e.ww * 0.35f, e.y + e.hh * 0.12f, e.x + e.ww * 0.65f, e.y + e.hh * 0.25f, paint)
                }
                KIND_SLIME -> {
                    // чёрная обводка, чтобы слизень читался на фоне
                    paint.color = 0xFF000000.toInt()
                    c.drawRect(e.x - px * 0.8f, e.y - px * 0.8f, e.x + e.ww + px * 0.8f, e.y + e.hh + px * 0.8f, paint)
                    paint.color = 0xFF7CFF4C.toInt()
                    val sq = 1f + sin(animT * 4f + e.x) * 0.10f
                    c.drawRect(e.x, e.y + e.hh * (1f - 1f / sq), e.x + e.ww, e.y + e.hh, paint)
                    paint.color = 0xFF1B3A0A.toInt()
                    c.drawRect(e.x + e.ww * 0.22f, e.y + e.hh * 0.40f, e.x + e.ww * 0.42f, e.y + e.hh * 0.64f, paint)
                    c.drawRect(e.x + e.ww * 0.58f, e.y + e.hh * 0.40f, e.x + e.ww * 0.78f, e.y + e.hh * 0.64f, paint)
                    // блик
                    paint.color = 0xFFD8FFD0.toInt()
                    c.drawRect(e.x + e.ww * 0.10f, e.y + e.hh * 0.12f, e.x + e.ww * 0.30f, e.y + e.hh * 0.26f, paint)
                }
                KIND_FLYER -> {
                    val flap = sin(animT * 12f) * e.hh * 0.2f
                    // обводка
                    paint.color = 0xFF000000.toInt()
                    c.drawRect(e.x - px * 0.8f, e.y + flap - px * 0.8f, e.x + e.ww + px * 0.8f, e.y + e.hh * 0.7f + flap + px * 0.8f, paint)
                    // крылья
                    paint.color = 0xFFFFE14D.toInt()
                    c.drawRect(e.x, e.y + flap, e.x + e.ww * 0.42f, e.y + e.hh * 0.62f + flap, paint)
                    c.drawRect(e.x + e.ww * 0.58f, e.y + flap, e.x + e.ww, e.y + e.hh * 0.62f + flap, paint)
                    // тело
                    paint.color = 0xFFFF3D3D.toInt()
                    c.drawRect(e.x + e.ww * 0.34f, e.y + e.hh * 0.10f + flap, e.x + e.ww * 0.66f, e.y + e.hh * 0.85f + flap, paint)
                    // глаза
                    paint.color = Color.WHITE
                    c.drawRect(e.x + e.ww * 0.38f, e.y + e.hh * 0.25f + flap, e.x + e.ww * 0.47f, e.y + e.hh * 0.42f + flap, paint)
                    c.drawRect(e.x + e.ww * 0.53f, e.y + e.hh * 0.25f + flap, e.x + e.ww * 0.62f, e.y + e.hh * 0.42f + flap, paint)
                }
                KIND_DOG -> {
                    paint.color = C_BLACK
                    c.drawRect(e.x - px * 0.8f, e.y - px * 0.8f, e.x + e.ww + px * 0.8f, e.y + e.hh + px * 0.8f, paint)
                    // тело
                    paint.color = 0xFF8D6E63.toInt()
                    c.drawRect(e.x, e.y + e.hh * 0.30f, e.x + e.ww, e.y + e.hh * 0.80f, paint)
                    // голова с мордой
                    val hd = if (e.dir > 0) 0.62f else 0.05f
                    paint.color = 0xFF8D6E63.toInt()
                    c.drawRect(e.x + e.ww * hd, e.y + e.hh * 0.10f, e.x + e.ww * (hd + 0.33f), e.y + e.hh * 0.55f, paint)
                    // ухо
                    paint.color = 0xFF5D4037.toInt()
                    c.drawRect(e.x + e.ww * (hd + 0.06f), e.y - px * 0.4f, e.x + e.ww * (hd + 0.20f), e.y + e.hh * 0.18f, paint)
                    // глаз
                    paint.color = Color.WHITE
                    c.drawRect(e.x + e.ww * (hd + 0.10f), e.y + e.hh * 0.22f, e.x + e.ww * (hd + 0.18f), e.y + e.hh * 0.32f, paint)
                    paint.color = 0xFF101010.toInt()
                    c.drawRect(e.x + e.ww * (hd + 0.12f), e.y + e.hh * 0.24f, e.x + e.ww * (hd + 0.17f), e.y + e.hh * 0.30f, paint)
                    // нос
                    paint.color = 0xFF101010.toInt()
                    c.drawRect(e.x + e.ww * (hd + 0.28f), e.y + e.hh * 0.38f, e.x + e.ww * (hd + 0.34f), e.y + e.hh * 0.44f, paint)
                    // лапы — перебирают
                    paint.color = 0xFF6D4C41.toInt()
                    val lg = if (e.charge > 0.3f) sin(e.windUp) * px * 1.2f else 0f
                    c.drawRect(e.x + e.ww * 0.14f + lg, e.y + e.hh * 0.78f, e.x + e.ww * 0.30f + lg, e.y + e.hh, paint)
                    c.drawRect(e.x + e.ww * 0.66f - lg, e.y + e.hh * 0.78f, e.x + e.ww * 0.82f - lg, e.y + e.hh, paint)
                    // хвост
                    paint.color = 0xFF8D6E63.toInt()
                    c.drawRect(
                        if (e.dir > 0) e.x - e.ww * 0.22f else e.x + e.ww,
                        e.y + e.hh * 0.28f,
                        if (e.dir > 0) e.x else e.x + e.ww * 1.22f,
                        e.y + e.hh * 0.38f, paint
                    )
                }
                KIND_SNOWMAN_E -> {
                    paint.color = C_BLACK
                    c.drawRect(e.x - px * 0.8f, e.y - px * 0.8f, e.x + e.ww + px * 0.8f, e.y + e.hh + px * 0.8f, paint)
                    // нижний шар
                    paint.color = 0xFFFFFFFF.toInt()
                    c.drawRect(e.x, e.y + e.hh * 0.58f, e.x + e.ww, e.y + e.hh, paint)
                    // верхний шар
                    c.drawRect(e.x + e.ww * 0.14f, e.y + e.hh * 0.10f, e.x + e.ww * 0.86f, e.y + e.hh * 0.60f, paint)
                    // ведро на голове
                    paint.color = 0xFF546E7A.toInt()
                    c.drawRect(e.x + e.ww * 0.24f, e.y - px * 0.2f, e.x + e.ww * 0.76f, e.y + e.hh * 0.14f, paint)
                    // глаза
                    paint.color = 0xFF101010.toInt()
                    c.drawRect(e.x + e.ww * 0.32f, e.y + e.hh * 0.24f, e.x + e.ww * 0.42f, e.y + e.hh * 0.34f, paint)
                    c.drawRect(e.x + e.ww * 0.58f, e.y + e.hh * 0.24f, e.x + e.ww * 0.68f, e.y + e.hh * 0.34f, paint)
                    // морковка
                    paint.color = 0xFFFF7043.toInt()
                    c.drawRect(e.x + e.ww * 0.46f, e.y + e.hh * 0.38f, e.x + e.ww * 0.56f, e.y + e.hh * 0.48f, paint)
                    // рука с снежком и замах
                    val arm = if (e.windUp > 0f) e.windUp * px * 3f else 0f
                    paint.color = 0xFF795548.toInt()
                    c.drawRect(e.x + e.ww * 0.72f, e.y + e.hh * 0.30f - arm, e.x + e.ww * 1.10f, e.y + e.hh * 0.38f - arm, paint)
                    paint.color = 0xFFFFFFFF.toInt()
                    c.drawRect(e.x + e.ww * 1.02f, e.y + e.hh * 0.24f - arm, e.x + e.ww * 1.20f, e.y + e.hh * 0.40f - arm, paint)
                }
                KIND_PENGUIN -> {
                    paint.color = C_BLACK
                    c.drawRect(e.x - px * 0.8f, e.y - px * 0.8f, e.x + e.ww + px * 0.8f, e.y + e.hh + px * 0.8f, paint)
                    paint.color = 0xFF263238.toInt()
                    c.drawRect(e.x, e.y + e.hh * 0.15f, e.x + e.ww, e.y + e.hh, paint)
                    paint.color = 0xFFFFFFFF.toInt()
                    c.drawRect(e.x + e.ww * 0.28f, e.y + e.hh * 0.32f, e.x + e.ww * 0.82f, e.y + e.hh * 0.95f, paint)
                    // клюв
                    paint.color = 0xFFFFB300.toInt()
                    c.drawRect(e.x + e.ww * 0.60f, e.y + e.hh * 0.20f, e.x + e.ww * 0.92f, e.y + e.hh * 0.32f, paint)
                    // глаз
                    paint.color = 0xFFFFFFFF.toInt()
                    c.drawRect(e.x + e.ww * 0.44f, e.y + e.hh * 0.16f, e.x + e.ww * 0.56f, e.y + e.hh * 0.28f, paint)
                    paint.color = 0xFF101010.toInt()
                    c.drawRect(e.x + e.ww * 0.47f, e.y + e.hh * 0.19f, e.x + e.ww * 0.53f, e.y + e.hh * 0.25f, paint)
                    // лапы
                    paint.color = 0xFFFFB300.toInt()
                    c.drawRect(e.x + e.ww * 0.22f, e.y + e.hh * 0.94f, e.x + e.ww * 0.44f, e.y + e.hh * 1.06f, paint)
                    c.drawRect(e.x + e.ww * 0.66f, e.y + e.hh * 0.94f, e.x + e.ww * 0.88f, e.y + e.hh * 1.06f, paint)
                }
                KIND_CACTUS -> {
                    paint.color = C_BLACK
                    c.drawRect(e.x - px * 0.8f, e.y - px * 0.8f, e.x + e.ww + px * 0.8f, e.y + e.hh + px * 0.8f, paint)
                    paint.color = 0xFF2E7D32.toInt()
                    c.drawRect(e.x + e.ww * 0.20f, e.y, e.x + e.ww * 0.80f, e.y + e.hh * 0.80f, paint)
                    c.drawRect(e.x, e.y + e.hh * 0.32f, e.x + e.ww * 0.24f, e.y + e.hh * 0.52f, paint)
                    c.drawRect(e.x + e.ww * 0.76f, e.y + e.hh * 0.32f, e.x + e.ww, e.y + e.hh * 0.52f, paint)
                    // глаза
                    paint.color = Color.WHITE
                    c.drawRect(e.x + e.ww * 0.32f, e.y + e.hh * 0.24f, e.x + e.ww * 0.44f, e.y + e.hh * 0.36f, paint)
                    c.drawRect(e.x + e.ww * 0.56f, e.y + e.hh * 0.24f, e.x + e.ww * 0.68f, e.y + e.hh * 0.36f, paint)
                    paint.color = 0xFF101010.toInt()
                    c.drawRect(e.x + e.ww * 0.35f, e.y + e.hh * 0.27f, e.x + e.ww * 0.41f, e.y + e.hh * 0.33f, paint)
                    c.drawRect(e.x + e.ww * 0.59f, e.y + e.hh * 0.27f, e.x + e.ww * 0.65f, e.y + e.hh * 0.33f, paint)
                    // ноги
                    paint.color = 0xFF1B5E20.toInt()
                    c.drawRect(e.x + e.ww * 0.28f, e.y + e.hh * 0.78f, e.x + e.ww * 0.42f, e.y + e.hh, paint)
                    c.drawRect(e.x + e.ww * 0.58f, e.y + e.hh * 0.78f, e.x + e.ww * 0.72f, e.y + e.hh, paint)
                }
                KIND_SPIDER -> {
                    paint.color = C_BLACK
                    c.drawRect(e.x - px * 0.8f, e.y - px * 0.8f, e.x + e.ww + px * 0.8f, e.y + e.hh + px * 0.8f, paint)
                    paint.color = 0xFF37474F.toInt()
                    c.drawRect(e.x + e.ww * 0.18f, e.y + e.hh * 0.30f, e.x + e.ww * 0.82f, e.y + e.hh * 0.85f, paint)
                    // лапки
                    paint.color = 0xFF546E7A.toInt()
                    for (k in 0 until 3) {
                        val ly = e.y + e.hh * (0.40f + k * 0.15f)
                        c.drawRect(e.x - e.ww * 0.16f, ly, e.x + e.ww * 0.22f, ly + px * 0.7f, paint)
                        c.drawRect(e.x + e.ww * 0.78f, ly, e.x + e.ww * 1.16f, ly + px * 0.7f, paint)
                    }
                    // глаза светятся
                    paint.color = 0xFFFF1744.toInt()
                    c.drawRect(e.x + e.ww * 0.28f, e.y + e.hh * 0.42f, e.x + e.ww * 0.42f, e.y + e.hh * 0.54f, paint)
                    c.drawRect(e.x + e.ww * 0.58f, e.y + e.hh * 0.42f, e.x + e.ww * 0.72f, e.y + e.hh * 0.54f, paint)
                    // нить вверх
                    paint.color = 0x88FFFFFF.toInt()
                    c.drawRect(e.x + e.ww * 0.48f, 0f, e.x + e.ww * 0.52f, e.y, paint)
                }
                KIND_ROLLER -> {
                    paint.color = C_BLACK
                    c.drawRect(e.x - px * 0.8f, e.y - px * 0.8f, e.x + e.ww + px * 0.8f, e.y + e.hh + px * 0.8f, paint)
                    paint.color = 0xFFEF6C00.toInt()
                    c.drawRect(e.x, e.y, e.x + e.ww, e.y + e.hh, paint)
                    paint.color = 0xFFFFB74D.toInt()
                    val off = (animT * 40f) % (px * 4f)
                    var sx2 = e.x
                    while (sx2 < e.x + e.ww) {
                        c.drawRect(sx2 + off, e.y + e.hh * 0.35f, sx2 + off + px * 2f, e.y + e.hh * 0.65f, paint)
                        sx2 += px * 4f
                    }
                }
            }
        }
    }

    private fun drawWolfBoss(c: Canvas, b: Boss) {
        val flash = b.hurtFlash > 0f && ((b.hurtFlash * 20).toInt() % 2 == 0)
        val fur = if (flash) 0xFFFFD0D0.toInt() else 0xFF6D7378.toInt()
        val furDark = 0xFF4A5055.toInt()
        val d = b.dir
        val cx = b.x + b.ww / 2f
        val bob = sin(b.legPhase) * px * 1.2f

        // тень
        paint.color = 0x55000000
        c.drawRect(b.x + b.ww * 0.08f, groundY - px * 1.2f, b.x + b.ww * 0.92f, groundY, paint)

        // ── тело ──
        paint.color = C_BLACK
        c.drawRect(b.x - px * 1.2f, b.y + b.hh * 0.22f - px, b.x + b.ww + px * 1.2f, b.y + b.hh * 0.82f + px, paint)
        paint.color = fur
        c.drawRect(b.x, b.y + b.hh * 0.24f, b.x + b.ww, b.y + b.hh * 0.80f, paint)
        paint.color = furDark
        c.drawRect(b.x, b.y + b.hh * 0.64f, b.x + b.ww, b.y + b.hh * 0.80f, paint)

        // ── лапы ──
        paint.color = furDark
        for (k in 0 until 2) {
            val swing = sin(b.legPhase + k * 3.14f) * px * 2.2f
            val lx = b.x + b.ww * (0.16f + k * 0.52f) + swing
            c.drawRect(lx, b.y + b.hh * 0.76f, lx + px * 4f, b.y + b.hh * 0.99f, paint)
        }

        // ── голова ──
        val hw = b.ww * 0.42f
        val hxw = if (d > 0) b.x + b.ww * 0.78f else b.x - hw * 0.20f
        paint.color = C_BLACK
        c.drawRect(hxw - px, b.y + b.hh * 0.02f - px, hxw + hw + px, b.y + b.hh * 0.50f + px, paint)
        paint.color = fur
        c.drawRect(hxw, b.y + b.hh * 0.04f, hxw + hw, b.y + b.hh * 0.48f, paint)
        // морда
        paint.color = furDark
        c.drawRect(
            if (d > 0) hxw + hw * 0.55f else hxw - hw * 0.10f,
            b.y + b.hh * 0.26f,
            if (d > 0) hxw + hw * 1.05f else hxw + hw * 0.40f,
            b.y + b.hh * 0.42f, paint
        )
        // нос
        paint.color = 0xFF101010.toInt()
        c.drawRect(
            if (d > 0) hxw + hw * 0.92f else hxw - hw * 0.02f,
            b.y + b.hh * 0.29f,
            if (d > 0) hxw + hw * 1.04f else hxw + hw * 0.10f,
            b.y + b.hh * 0.35f, paint
        )
        // уши
        paint.color = furDark
        c.drawRect(hxw + hw * 0.10f, b.y - px * 0.4f, hxw + hw * 0.34f, b.y + b.hh * 0.12f, paint)
        c.drawRect(hxw + hw * 0.60f, b.y - px * 0.4f, hxw + hw * 0.84f, b.y + b.hh * 0.12f, paint)
        // глаз
        paint.color = 0xFFE53935.toInt()
        c.drawRect(hxw + hw * 0.34f, b.y + b.hh * 0.20f, hxw + hw * 0.56f, b.y + b.hh * 0.29f, paint)

        // ── хвост ──
        paint.color = fur
        val tailX = if (d > 0) b.x else b.x + b.ww
        c.drawRect(
            if (d > 0) tailX - px * 7f else tailX, b.y + b.hh * 0.18f + bob,
            if (d > 0) tailX else tailX + px * 7f, b.y + b.hh * 0.36f + bob, paint
        )

        // ── сковородка ──
        val swing = if (b.panSwing > 0f) sin((0.5f - b.panSwing) * 6.2831f) else 0f
        val armX = if (d > 0) b.x + b.ww * 0.86f else b.x - b.ww * 0.16f
        val armY = b.y + b.hh * 0.30f - swing * px * 6f
        // ручка
        paint.color = C_BLACK
        c.drawRect(armX - px * 0.9f, armY - px * 1.1f, armX + px * 8f, armY + px * 1.1f, paint)
        paint.color = 0xFF5D4037.toInt()
        c.drawRect(armX, armY - px * 0.6f, armX + px * 7f, armY + px * 0.6f, paint)
        // сковорода
        val panX = if (d > 0) armX + px * 7f else armX - px * 9f
        paint.color = C_BLACK
        c.drawRect(panX - px, armY - px * 4.2f, panX + px * 10f, armY + px * 4.2f, paint)
        paint.color = 0xFF37474F.toInt()
        c.drawRect(panX, armY - px * 3.4f, panX + px * 9f, armY + px * 3.4f, paint)
        paint.color = 0xFF546E7A.toInt()
        c.drawRect(panX + px, armY - px * 2.6f, panX + px * 8f, armY - px * 1.4f, paint)

        // вспышка при ударе
        if (b.panSwing > 0.40f) {
            paint.color = 0xCCFFF176.toInt()
            c.drawRect(panX - px * 3f, armY - px * 6f, panX + px * 12f, armY + px * 6f, paint)
        }
    }

    private fun drawSnowmanBoss(c: Canvas, b: Boss) {
        val flash = b.hurtFlash > 0f && ((b.hurtFlash * 20).toInt() % 2 == 0)
        val snow = if (flash) 0xFFFFB0B0.toInt() else 0xFFFFFFFF.toInt()
        val shade = 0xFFD8E4F0.toInt()
        val cx = b.x + b.ww / 2f
        val bob = sin(b.phase * 2.2f) * px * 1.2f

        // тень на мосту
        paint.color = 0x55000000
        c.drawRect(b.x + b.ww * 0.10f, groundY - px * 1.2f, b.x + b.ww * 0.90f, groundY, paint)

        // нижний шар
        paint.color = C_BLACK
        c.drawRect(b.x - px * 1.2f, b.y + b.hh * 0.52f + bob, b.x + b.ww + px * 1.2f, b.y + b.hh + px * 1.2f, paint)
        paint.color = snow
        c.drawRect(b.x, b.y + b.hh * 0.55f + bob, b.x + b.ww, b.y + b.hh + bob, paint)
        paint.color = shade
        c.drawRect(b.x, b.y + b.hh * 0.88f + bob, b.x + b.ww, b.y + b.hh + bob, paint)

        // средний шар
        paint.color = C_BLACK
        c.drawRect(b.x + b.ww * 0.10f - px, b.y + b.hh * 0.28f + bob, b.x + b.ww * 0.90f + px, b.y + b.hh * 0.60f + px, paint)
        paint.color = snow
        c.drawRect(b.x + b.ww * 0.10f, b.y + b.hh * 0.30f + bob, b.x + b.ww * 0.90f, b.y + b.hh * 0.60f + bob, paint)
        // пуговицы
        paint.color = 0xFF37474F.toInt()
        for (k in 0 until 3) {
            val by = b.y + b.hh * (0.35f + k * 0.075f) + bob
            c.drawRect(cx - px * 0.8f, by, cx + px * 0.8f, by + px * 1.6f, paint)
        }

        // голова
        paint.color = C_BLACK
        c.drawRect(b.x + b.ww * 0.20f - px, b.y + bob - px, b.x + b.ww * 0.80f + px, b.y + b.hh * 0.32f + px, paint)
        paint.color = snow
        c.drawRect(b.x + b.ww * 0.20f, b.y + bob, b.x + b.ww * 0.80f, b.y + b.hh * 0.32f + bob, paint)

        // ведро
        paint.color = C_BLACK
        c.drawRect(b.x + b.ww * 0.30f - px, b.y - px * 5.2f + bob, b.x + b.ww * 0.74f + px, b.y + bob + px, paint)
        paint.color = 0xFF546E7A.toInt()
        c.drawRect(b.x + b.ww * 0.30f, b.y - px * 5f + bob, b.x + b.ww * 0.74f, b.y + bob, paint)
        paint.color = 0xFF78909C.toInt()
        c.drawRect(b.x + b.ww * 0.30f, b.y - px * 5f + bob, b.x + b.ww * 0.40f, b.y + bob, paint)

        // глаза
        paint.color = 0xFF101010.toInt()
        val eyeY = b.y + b.hh * 0.10f + bob
        c.drawRect(b.x + b.ww * 0.32f, eyeY, b.x + b.ww * 0.44f, eyeY + px * 2.2f, paint)
        c.drawRect(b.x + b.ww * 0.56f, eyeY, b.x + b.ww * 0.68f, eyeY + px * 2.2f, paint)

        // морковка
        paint.color = 0xFFFF7043.toInt()
        c.drawRect(cx - px, b.y + b.hh * 0.17f + bob, cx + px * 5f, b.y + b.hh * 0.24f + bob, paint)

        // руки-палки, правая замахивается снежком
        val wind = if (b.throwWind > 0f) b.throwWind * px * 9f else 0f
        paint.color = 0xFF6D4C41.toInt()
        c.drawRect(b.x - px * 5f, b.y + b.hh * 0.40f + bob, b.x + b.ww * 0.12f, b.y + b.hh * 0.46f + bob, paint)
        c.drawRect(b.x + b.ww * 0.88f, b.y + b.hh * 0.40f - wind + bob, b.x + b.ww + px * 5f, b.y + b.hh * 0.46f - wind + bob, paint)

        // снежок в руке
        if (b.throwWind > 0f) {
            paint.color = C_BLACK
            c.drawRect(b.x + b.ww + px * 3f, b.y + b.hh * 0.30f - wind + bob, b.x + b.ww + px * 7.5f, b.y + b.hh * 0.44f - wind + bob, paint)
            paint.color = snow
            c.drawRect(b.x + b.ww + px * 4f, b.y + b.hh * 0.32f - wind + bob, b.x + b.ww + px * 6.5f, b.y + b.hh * 0.42f - wind + bob, paint)
        }
    }

    private fun drawBoss(c: Canvas) {
        val b = boss ?: return

        // ── СНЕГОВИК (12 уровень) ──
        if (b.kind == 1) {
            drawSnowmanBoss(c, b)
            return
        }
        // ── ВОЛК (18 уровень) ──
        if (b.kind == 2) {
            drawWolfBoss(c, b)
            return
        }

        // щупальца с потолка
        for (t in b.tentacles) {
            paint.color = C_BLACK
            var tyb = t.y
            while (tyb < t.y + t.len) {
                val wobb = sin((tyb * 0.05f + b.phase * 6f)) * px
                c.drawRect(t.x - px * 2.3f + wobb, tyb, t.x + px * 2.3f + wobb, tyb + px * 3f, paint)
                tyb += px * 3f
            }
            c.drawRect(t.x - px * 3.3f, t.y + t.len - px * 3.8f, t.x + px * 3.3f, t.y + t.len + px * 0.8f, paint)
            paint.color = 0xFFB23A9E.toInt()
            var ty = t.y
            while (ty < t.y + t.len) {
                val wob = sin((ty * 0.05f + b.phase * 6f)) * px
                c.drawRect(t.x - px * 1.5f + wob, ty, t.x + px * 1.5f + wob, ty + px * 3f, paint)
                ty += px * 3f
            }
            paint.color = 0xFFE05FD0.toInt()
            c.drawRect(t.x - px * 2.5f, t.y + t.len - px * 3f, t.x + px * 2.5f, t.y + t.len, paint)
        }

        val flash = b.hurtFlash > 0f && ((b.hurtFlash * 20).toInt() % 2 == 0)
        val body = if (flash) Color.WHITE else 0xFFFF4D3D.toInt()

        // лапы (ходят влево-вправо)
        for (i in 0 until 3) {
            val lx = b.x + b.ww * (0.18f + i * 0.30f)
            val swing = sin(b.legPhase + i * 0.7f) * px * 2.5f
            paint.color = 0xFFC42A1C.toInt()
            c.drawRect(lx + swing, b.y + b.hh * 0.72f, lx + swing + px * 2.5f, b.y + b.hh * 1.18f, paint)
            // клешня
            paint.color = body
            c.drawRect(lx + swing - px, b.y + b.hh * 1.12f, lx + swing + px * 3.6f, b.y + b.hh * 1.30f, paint)
        }

        // клацанье клешней
        val snap = sin(b.phase * 8f) * px * 2f

        // панцирь — чёрная обводка
        paint.color = C_BLACK
        c.drawRect(b.x - px * 1.2f, b.y - px * 1.2f, b.x + b.ww + px * 1.2f, b.y + b.hh + px * 1.2f, paint)
        // клешни обведены
        c.drawRect(b.x - px * 6f, b.y + b.hh * 0.35f + snap - px * 0.9f, b.x + px * 0.9f, b.y + b.hh * 0.62f + snap + px * 0.9f, paint)
        c.drawRect(b.x + b.ww - px * 0.9f, b.y + b.hh * 0.35f - snap - px * 0.9f, b.x + b.ww + px * 6f, b.y + b.hh * 0.62f - snap + px * 0.9f, paint)
        paint.color = body
        c.drawRect(b.x, b.y, b.x + b.ww, b.y + b.hh, paint)
        paint.color = 0xFFB5201A.toInt()
        c.drawRect(b.x, b.y + b.hh * 0.45f, b.x + b.ww, b.y + b.hh * 0.55f, paint)
        c.drawRect(b.x, b.y, b.x + b.ww * 0.10f, b.y + b.hh, paint)
        c.drawRect(b.x + b.ww * 0.90f, b.y, b.x + b.ww, b.y + b.hh, paint)

        // глаза на стебельках шевелятся
        val eyeBob = sin(b.phase * 3f) * px * 1.5f + b.jumpVy * 0.002f
        paint.color = 0xFFB5201A.toInt()
        c.drawRect(b.x + b.ww * 0.25f, b.y - px * 6f + eyeBob, b.x + b.ww * 0.30f, b.y, paint)
        c.drawRect(b.x + b.ww * 0.70f, b.y - px * 6f + eyeBob, b.x + b.ww * 0.75f, b.y, paint)
        paint.color = Color.WHITE
        c.drawRect(b.x + b.ww * 0.22f, b.y - px * 9f + eyeBob, b.x + b.ww * 0.34f, b.y - px * 5f + eyeBob, paint)
        c.drawRect(b.x + b.ww * 0.67f, b.y - px * 9f + eyeBob, b.x + b.ww * 0.79f, b.y - px * 5f + eyeBob, paint)
        paint.color = 0xFF101010.toInt()
        c.drawRect(b.x + b.ww * 0.25f, b.y - px * 8f + eyeBob, b.x + b.ww * 0.30f, b.y - px * 6f + eyeBob, paint)
        c.drawRect(b.x + b.ww * 0.70f, b.y - px * 8f + eyeBob, b.x + b.ww * 0.75f, b.y - px * 6f + eyeBob, paint)

        // клешни по бокам щёлкают
        paint.color = body
        c.drawRect(b.x - px * 5f, b.y + b.hh * 0.35f + snap, b.x, b.y + b.hh * 0.62f + snap, paint)
        c.drawRect(b.x + b.ww, b.y + b.hh * 0.35f - snap, b.x + b.ww + px * 5f, b.y + b.hh * 0.62f - snap, paint)

        // счётчик попаданий
        // шкала жизни босса — как жизнь героя и прогресс уровня, с чёрным контуром
        val barL = w / 2f - px * 24f
        val barR = w / 2f + px * 24f
        val barT = h * 0.13f
        val barH = px * 5f
        // чёрная рамка
        paint.color = C_BLACK
        c.drawRect(barL - px * 1.2f, barT - px * 1.2f, barR + px * 1.2f, barT + barH + px * 1.2f, paint)
        // фон
        paint.color = 0xFF3A3A3A.toInt()
        c.drawRect(barL, barT, barR, barT + barH, paint)
        // заполнение: красное, тает с попаданиями
        val bossHp = (1f - b.hits / 5f).coerceIn(0f, 1f)
        paint.color = if (bossHp > 0.4f) 0xFFE53935.toInt() else 0xFFFF6D3D.toInt()
        c.drawRect(barL, barT, barL + (barR - barL) * bossHp, barT + barH, paint)
        // светлая полоска сверху, как на других шкалах
        paint.color = 0xFFFF8A80.toInt()
        c.drawRect(barL, barT, barL + (barR - barL) * bossHp, barT + px * 1.2f, paint)
        // подпись
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = px * 3.6f
        c.drawText("КРАБ · ${b.hits}/5", w / 2f, barT - px * 2.6f, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    private fun drawGoal(c: Canvas) {
        val gx = goalX
        val top = groundY - h * 0.26f
        paint.color = C_BLACK
        c.drawRect(gx - px * 0.9f, top - px * 0.9f, gx + px * 18.9f, groundY, paint)
        paint.color = 0xFF00A800.toInt()
        c.drawRect(gx, top, gx + px * 2f, groundY, paint)
        c.drawRect(gx + px * 16f, top, gx + px * 18f, groundY, paint)
        c.drawRect(gx, top, gx + px * 18f, top + px * 2f, paint)
        paint.color = cGold
        val path = Path()
        path.moveTo(gx + px * 18f, top)
        path.lineTo(gx + px * 26f, top + h * 0.035f)
        path.lineTo(gx + px * 18f, top + h * 0.070f)
        path.close()
        c.drawPath(path, paint)
    }

    private fun drawBullets(c: Canvas) {
        for (b in heroBullets) {
            paint.color = cGold
            c.drawRect(b.x - px * 2f, b.y - px * 1.5f, b.x + px * 2f, b.y + px * 1.5f, paint)
            paint.color = 0xFFFFFBD0.toInt()
            c.drawRect(b.x - px, b.y - px * 0.7f, b.x + px, b.y + px * 0.7f, paint)
        }
        for (b in enemyBullets) {
            paint.color = if (b.vx == 0f) 0xFF4CD964.toInt() else 0xFFE53935.toInt()
            c.drawRect(b.x - px * 1.5f, b.y - px * 1.5f, b.x + px * 1.5f, b.y + px * 1.5f, paint)
        }
    }

    private fun drawHero(c: Canvas) {
        if (invulnMs > 0f && ((invulnMs.toInt() / 90) % 2 == 0)) return

        val hh = if (sliding) heroH * 0.55f else heroH
        val top = if (sliding) hy + heroH - hh else hy
        val step = if (onGround && abs(hvx) > 1f) (sin(animT * 16f) * px).toFloat() else 0f

        // общий чёрный контур персонажа
        paint.color = C_BLACK
        val pad = px * 0.9f
        c.drawRect(hx - heroW * 0.45f * facing - pad, top + hh * 0.40f, hx + heroW + pad, top + hh + pad, paint)
        c.drawRect(hx - px * 2f, top - px * 3f, hx + heroW + px * 2f, top + hh * 0.34f, paint)

        // ноги
        paint.color = 0xFF1B5E20.toInt()
        c.drawRect(hx + heroW * 0.15f + step, top + hh * 0.75f, hx + heroW * 0.42f + step, top + hh, paint)
        c.drawRect(hx + heroW * 0.58f - step, top + hh * 0.75f, hx + heroW * 0.85f - step, top + hh, paint)

        // тело
        paint.color = 0xFFFF8A00.toInt()
        c.drawRect(hx, top + hh * 0.22f, hx + heroW, top + hh * 0.80f, paint)
        paint.color = 0xFFFFD8A0.toInt()
        c.drawRect(hx + heroW * 0.22f, top + hh * 0.45f, hx + heroW * 0.78f, top + hh * 0.78f, paint)

        // голова
        paint.color = 0xFFFF8A00.toInt()
        c.drawRect(hx, top, hx + heroW, top + hh * 0.32f, paint)
        // уши
        c.drawRect(hx - px, top - px * 2f, hx + px * 2f, top + px, paint)
        c.drawRect(hx + heroW - px * 2f, top - px * 2f, hx + heroW + px, top + px, paint)
        // глаза
        paint.color = Color.WHITE
        val ex1 = if (facing > 0) 0.48f else 0.22f
        c.drawRect(hx + heroW * ex1, top + hh * 0.10f, hx + heroW * (ex1 + 0.16f), top + hh * 0.22f, paint)
        paint.color = 0xFF101010.toInt()
        c.drawRect(hx + heroW * (ex1 + 0.05f), top + hh * 0.13f, hx + heroW * (ex1 + 0.11f), top + hh * 0.19f, paint)

        // хвост
        paint.color = 0xFFFF8A00.toInt()
        c.drawRect(hx - heroW * 0.45f * facing, top + hh * 0.45f, hx, top + hh * 0.65f, paint)
    }

    private fun drawHud(c: Canvas) {
        val b = if (basis > 0f) basis else min(w, h)
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.LEFT

        // ── шкала жизни ──
        val barL = px * 4f
        val barR = barL + b * 0.40f
        val barT = px * 3f
        val barH = px * 5f
        paint.color = 0xFF000000.toInt()
        c.drawRect(barL - px, barT - px, barR + px, barT + barH + px, paint)
        paint.color = 0xFF3A3A3A.toInt()
        c.drawRect(barL, barT, barR, barT + barH, paint)
        val frac = (hp / 100f).coerceIn(0f, 1f)
        paint.color = when {
            frac > 0.6f -> 0xFF00C000.toInt()
            frac > 0.3f -> 0xFFFCD800.toInt()
            else -> 0xFFE53935.toInt()
        }
        c.drawRect(barL, barT, barL + (barR - barL) * frac, barT + barH, paint)
        paint.color = Color.WHITE
        paint.textSize = px * 4f
        c.drawText("${hp.toInt()}%", barR + px * 2f, barT + barH, paint)

        // ── уровень ──
        paint.textSize = px * 4f
        c.drawText("Уровень $level · $levelMeters м", barL, barT + barH + px * 6f, paint)

        // ── кнопка списка уровней ──
        val lvBtn = RectF(w - px * 26f, barT + barH + px * 2f, w - px * 4f, barT + barH + px * 11f)
        paint.color = 0xFF000000.toInt()
        c.drawRect(lvBtn.left - px, lvBtn.top - px, lvBtn.right + px, lvBtn.bottom + px, paint)
        paint.color = 0xFF202020.toInt()
        c.drawRect(lvBtn, paint)
        paint.color = cGold
        paint.textSize = px * 4f
        paint.textAlign = Paint.Align.CENTER
        c.drawText("УРОВНИ", lvBtn.centerX(), lvBtn.centerY() + px * 1.5f, paint)
        paint.textAlign = Paint.Align.LEFT
        levelBtnRect = lvBtn

        // ── монеты: под кнопкой уровней, в чёрной рамке ──
        val mx = lvBtn.left
        val mRight = lvBtn.right
        val cy2 = lvBtn.bottom + px * 7f
        paint.color = 0xFF000000.toInt()
        c.drawRect(mx - px * 1.5f, cy2 - px * 3.5f, mRight + px * 1.5f, cy2 + px * 3.5f, paint)
        paint.color = 0xCC101010.toInt()
        c.drawRect(mx - px * 0.5f, cy2 - px * 2.5f, mRight + px * 0.5f, cy2 + px * 2.5f, paint)
        paint.color = 0xFF000000.toInt()
        c.drawRect(mx - px * 0.8f, cy2 - px * 2.8f, mx + px * 4.8f, cy2 + px * 2.8f, paint)
        paint.color = cGold
        c.drawRect(mx, cy2 - px * 2f, mx + px * 4f, cy2 + px * 2f, paint)
        paint.color = Color.WHITE
        paint.textSize = px * 4f
        c.drawText("$coinsGot/100", mx + px * 6.5f, cy2 + px * 1.6f, paint)

        // ── слитки: отдельной строкой ниже монет ──
        val cy3 = cy2 + px * 10f
        paint.color = 0xFF000000.toInt()
        c.drawRect(mx - px * 1.5f, cy3 - px * 3.5f, mRight + px * 1.5f, cy3 + px * 3.5f, paint)
        paint.color = 0xCC101010.toInt()
        c.drawRect(mx - px * 0.5f, cy3 - px * 2.5f, mRight + px * 0.5f, cy3 + px * 2.5f, paint)
        paint.color = 0xFF000000.toInt()
        c.drawRect(mx - px * 0.8f, cy3 - px * 2.8f, mx + px * 6.8f, cy3 + px * 2.8f, paint)
        paint.color = 0xFFE8A000.toInt()
        c.drawRect(mx, cy3 - px * 2f, mx + px * 6f, cy3 + px * 2f, paint)
        paint.color = Color.WHITE
        c.drawText("$ingotsGot/3", mx + px * 8.5f, cy3 + px * 1.6f, paint)

        // ── полоса прогресса ──
        val pL = w * 0.74f
        val pR = w - px * 4f
        val pH = px * 3f
        val pY = barT + barH / 2f - pH / 2f
        paint.color = 0xFF000000.toInt()
        c.drawRect(pL - px, pY - px, pR + px, pY + pH + px, paint)
        paint.color = 0xFF3A3A3A.toInt()
        c.drawRect(pL, pY, pR, pY + pH, paint)
        val prog = if (bossMode) 1f else (hx / max(1f, goalX)).coerceIn(0f, 1f)
        paint.color = 0xFF00C000.toInt()
        c.drawRect(pL, pY, pL + (pR - pL) * prog, pY + pH, paint)
        paint.color = Color.WHITE
        c.drawRect(pR - px, pY - px * 2f, pR, pY + pH + px * 2f, paint)
    }

    private fun drawButtons(c: Canvas) {
        drawArrow(c, btnLeft, -1, 0xFFB0B0B0.toInt())
        drawArrow(c, btnRight, 1, 0xFFB0B0B0.toInt())
        drawArrow(c, btnJump, -2, 0xFF9CCC65.toInt())
        drawBtn(c, btnShoot, "✦", 0xFFFF8A65.toInt())
    }

    /** Стрелка: dir = -1 влево, 1 вправо, -2 вверх, 2 вниз */
    private fun drawArrow(c: Canvas, r: RectF, dir: Int, color: Int) {
        if (r.width() <= 0f) return
        paint.style = Paint.Style.FILL
        paint.color = 0x88101010.toInt()
        c.drawRoundRect(r, px * 2f, px * 2f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = px
        paint.color = color
        c.drawRoundRect(r, px * 2f, px * 2f, paint)
        paint.style = Paint.Style.FILL
        paint.color = color

        val cx = r.centerX()
        val cy = r.centerY()
        val a = r.width() * 0.26f
        val path = Path()
        when (dir) {
            -1 -> { path.moveTo(cx - a, cy); path.lineTo(cx + a * 0.7f, cy - a); path.lineTo(cx + a * 0.7f, cy + a) }
            1 -> { path.moveTo(cx + a, cy); path.lineTo(cx - a * 0.7f, cy - a); path.lineTo(cx - a * 0.7f, cy + a) }
            -2 -> { path.moveTo(cx, cy - a); path.lineTo(cx - a, cy + a * 0.7f); path.lineTo(cx + a, cy + a * 0.7f) }
            else -> { path.moveTo(cx, cy + a); path.lineTo(cx - a, cy - a * 0.7f); path.lineTo(cx + a, cy - a * 0.7f) }
        }
        path.close()
        c.drawPath(path, paint)
    }

    private fun drawBtn(c: Canvas, r: RectF, label: String, color: Int) {
        if (r.width() <= 0f) return
        paint.style = Paint.Style.FILL
        paint.color = 0x88101010.toInt()
        c.drawRoundRect(r, px * 2f, px * 2f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = px
        paint.color = color
        c.drawRoundRect(r, px * 2f, px * 2f, paint)
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = r.width() * 0.72f
        c.drawText(label, r.centerX(), r.centerY() + r.width() * 0.26f, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    private fun drawLevelSelect(c: Canvas) {
        paint.color = 0xD9000000.toInt()
        c.drawRect(0f, 0f, w, h, paint)

        paint.textAlign = Paint.Align.CENTER
        paint.color = cGold
        paint.textSize = px * 7f
        c.drawText("УРОВНИ", w / 2f, h * 0.14f, paint)

        levelButtons.clear()
        val bw = w * 0.26f
        val bh = basis * 0.10f
        val gapX = w * 0.03f
        val gapY = basis * 0.035f
        val startY = h * 0.24f
        for (i in 0 until totalLevels) {
            val col = i % 3
            val row = i / 3
            val left = w / 2f - (bw * 1.5f + gapX) + col * (bw + gapX)
            val top = startY + row * (bh + gapY)
            val r = RectF(left, top, left + bw, top + bh)
            levelButtons.add(r)

            val open = i + 1 <= maxUnlocked
            // чёрная обводка
            paint.color = C_BLACK
            c.drawRoundRect(RectF(r.left - px, r.top - px, r.right + px, r.bottom + px), px * 2f, px * 2f, paint)
            paint.color = when {
                !open -> 0xFF4A4A4A.toInt()          // закрытый — тёмно-серый
                i + 1 == level -> 0xFF00A800.toInt() // текущий — зелёный
                else -> 0xFF3F51B5.toInt()           // открытый — синий
            }
            c.drawRoundRect(r, px * 2f, px * 2f, paint)
            paint.color = if (open) Color.WHITE else 0xFF9A9A9A.toInt()
            paint.textSize = px * 4f
            val meters = when (i) { 0 -> "300 м"; 1 -> "500 м"; 2 -> "800 м"; 3 -> "1000 м"; else -> "БОСС" }
            val label = if (open) "${i + 1}. $meters" else "${i + 1}. 🔒"
            c.drawText(label, r.centerX(), r.centerY() + px * 1.5f, paint)
        }

        paint.color = 0xFFB0B0B0.toInt()
        paint.textSize = px * 3.5f
        c.drawText("закрытые уровни открываются после прохождения предыдущего", w / 2f, h * 0.90f, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    private fun drawDead(c: Canvas) {
        paint.color = 0xB3000000.toInt()
        c.drawRect(0f, 0f, w, h, paint)
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.WHITE
        paint.textSize = px * 10f
        c.drawText("GAME OVER", w / 2f, h * 0.30f, paint)
        paint.textSize = px * 5f
        paint.color = cGold
        c.drawText("Монет: $coinsGot   Слитков: $ingotsGot/3", w / 2f, h * 0.38f, paint)

        val bw = w * 0.34f
        val bh = basis * 0.11f
        val gap = w * 0.04f

        // Продолжить за 25 монет — только если монет хватает и ещё не брали
        if (!usedContinue && coinsGot >= continueCost) {
            val c1 = RectF(w / 2f - bw - gap / 2f, h * 0.50f, w / 2f - gap / 2f, h * 0.50f + bh)
            continueBtn = c1
            paint.color = 0xFF00A800.toInt()
            c.drawRoundRect(c1, px * 2f, px * 2f, paint)
            paint.color = Color.WHITE
            paint.textSize = px * 4.5f
            c.drawText("ПРОДОЛЖИТЬ", c1.centerX(), c1.top + bh * 0.42f, paint)
            paint.textSize = px * 4f
            paint.color = cGold
            c.drawText("$continueCost монет", c1.centerX(), c1.top + bh * 0.82f, paint)
        } else {
            continueBtn = RectF()
        }

        val zx = if (continueBtn.width() > 0f) w / 2f + gap / 2f else w / 2f - bw / 2f
        val c2 = RectF(zx, h * 0.50f, zx + bw, h * 0.50f + bh)
        paint.color = 0xFF3F51B5.toInt()
        c.drawRoundRect(c2, px * 2f, px * 2f, paint)
        paint.color = Color.WHITE
        paint.textSize = px * 4.5f
        c.drawText("ЗАНОВО", c2.centerX(), c2.top + bh * 0.62f, paint)
        restartBtnRect = c2

        paint.color = Color.WHITE
        paint.textSize = px * 4f
        c.drawText("стрелки — в меню уровней", w / 2f, h * 0.72f, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    private fun drawWin(c: Canvas) {
        paint.color = 0xB3000000.toInt()
        c.drawRect(0f, 0f, w, h, paint)
        paint.textAlign = Paint.Align.CENTER
        paint.color = 0xFF00C000.toInt()
        paint.textSize = px * 8f
        val text = if (level < totalLevels) "УРОВЕНЬ $level ПРОЙДЕН" else "БОСС ПОБЕЖДЁН!"
        c.drawText(text, w / 2f, h * 0.36f, paint)
        paint.color = Color.WHITE
        paint.textSize = px * 5f
        c.drawText("Монет: $coinsGot/100   Слитков: $ingotsGot/3", w / 2f, h * 0.46f, paint)

        val bw = w * 0.30f
        val bh = basis * 0.11f
        val by = h * 0.56f
        paint.style = Paint.Style.FILL
        if (level < totalLevels) {
            paint.color = 0xFF00A800.toInt()
            c.drawRoundRect(RectF(w * 0.18f, by, w * 0.18f + bw, by + bh), px * 2f, px * 2f, paint)
            paint.color = Color.WHITE
            paint.textSize = px * 5f
            c.drawText("ДАЛЬШЕ", w * 0.18f + bw / 2f, by + bh * 0.62f, paint)
        }
        paint.color = 0xFF3F51B5.toInt()
        c.drawRoundRect(RectF(w - w * 0.18f - bw, by, w - w * 0.18f, by + bh), px * 2f, px * 2f, paint)
        paint.color = Color.WHITE
        paint.textSize = px * 5f
        c.drawText(if (level < totalLevels) "ЗАНОВО" else "СНАЧАЛА", w - w * 0.18f - bw / 2f, by + bh * 0.62f, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    fun tapWinButtons(x: Float, y: Float): Boolean {
        if (!won) return false
        val bw = w * 0.30f
        val bh = basis * 0.11f
        val by = h * 0.56f
        if (level < totalLevels) {
            if (x in w * 0.18f..(w * 0.18f + bw) && y in by..(by + bh)) {
                setLevel(level + 1)
                return true
            }
        }
        if (x in (w - w * 0.18f - bw)..(w - w * 0.18f) && y in by..(by + bh)) {
            setLevel(if (level < totalLevels) level else 1)
            return true
        }
        return false
    }

    companion object {
        const val KIND_DOG = 5        // собака: бежит при подходе ближе 15 м, 1 урон
        const val KIND_SNOWMAN_E = 6  // снеговик-стрелок: кидает снежки
        const val KIND_PENGUIN = 7    // пингвин-катушка: катится, скользит
        const val KIND_CACTUS = 8     // кактус на ногах
        const val KIND_SPIDER = 9     // паук
        const val KIND_ARCHER = 1
        const val KIND_SLIME = 2
        const val KIND_FLYER = 3
        const val KIND_ROLLER = 4
    }
}
