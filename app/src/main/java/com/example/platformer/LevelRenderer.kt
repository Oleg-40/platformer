package com.example.platformer

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.sin

/**
 * Рисует уровень примитивами (без картинок).
 * Когда нарисуем спрайты — заменим вызовы drawXXX на drawBitmap.
 */
class LevelRenderer {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()
    private val t = Level1.TILE

    fun draw(c: Canvas, camX: Float, camY: Float, collected: Set<Int>, time: Float) {
        drawBackground(c, camX)

        // --- земля и платформы ---
        for (s in Level1.solids) {
            paint.color = Color.parseColor("#6D4C41")
            rect.set(
                s.x * t - camX, s.y * t - camY,
                s.right * t - camX, s.bottom * t - camY
            )
            c.drawRect(rect, paint)

            // тёмная «шапка» сверху
            paint.color = Color.parseColor("#4E342E")
            c.drawRect(rect.left, rect.top, rect.right, rect.top + 8f, paint)
        }

        // --- лава ---
        paint.color = Color.parseColor("#E65100")
        for (l in Level1.lava) {
            rect.set(
                l.x * t - camX, l.y * t - camY,
                l.right * t - camX, l.bottom * t - camY
            )
            c.drawRect(rect, paint)
        }

        // --- шипы ---
        paint.color = Color.parseColor("#B0BEC5")
        for (s in Level1.spikes) {
            for (i in 0 until s.w) {
                val x = (s.x + i) * t - camX
                val y = (s.y + 1) * t - camY
                path.reset()
                path.moveTo(x, y)
                path.lineTo(x + t / 2f, y - t * 0.8f)
                path.lineTo(x + t, y)
                path.close()
                c.drawPath(path, paint)
            }
        }

        // --- движущиеся платформы ---
        paint.color = Color.parseColor("#8D6E63")
        for (m in Level1.movers) {
            val wob = (m.x + (m.toX - m.x) *
                (0.5f + 0.5f * sin(time * m.speed * 2f))).toInt()
            rect.set(
                wob * t - camX, m.y * t - camY,
                (wob + 3) * t - camX, (m.y + 1) * t - camY
            )
            c.drawRect(rect, paint)
        }

        // --- верёвка ---
        paint.color = Color.parseColor("#8D6E63")
        paint.strokeWidth = 5f
        for (r in Level1.ropes) {
            val sway = sin(time * 2f) * t * 0.5f
            c.drawLine(
                r.x * t + t / 2f - camX, r.y * t - camY,
                r.x * t + t / 2f + sway - camX, (r.y + r.length) * t - camY, paint
            )
        }

        // --- монеты ---
        for ((i, co) in Level1.coins.withIndex()) {
            if (collected.contains(i)) continue
            val cx = co.first * t + t / 2f - camX
            val cy = co.second * t + t / 2f - camY + sin(time * 4f + i) * 4f
            paint.color = Color.parseColor("#FFD54F")
            c.drawCircle(cx, cy, t * 0.28f, paint)
        }

        // --- враги ---
        paint.color = Color.parseColor("#8E24AA")
        for (e in Level1.enemies) {
            val cx = e.x * t + t / 2f - camX
            val cy = e.y * t + t / 2f - camY
            c.drawCircle(cx, cy, t * 0.4f, paint)
        }

        // --- чекпоинты (флажки) ---
        for (cp in Level1.checkpoints) {
            val x = cp.x * t - camX
            val y = cp.y * t - camY
            paint.color = Color.parseColor("#43A047")
            c.drawLine(x, y, x, y - t, paint)
            paint.color = Color.parseColor("#66BB6A")
            c.drawRect(x, y - t, x + t * 0.8f, y - t * 0.6f, paint)
        }

        // --- сундук ---
        for (ch in Level1.chests) {
            rect.set(
                ch.x * t - camX, ch.y * t - camY,
                (ch.x + 1) * t - camX, (ch.y + 1) * t - camY
            )
            paint.color = Color.parseColor("#8D6E63")
            c.drawRect(rect, paint)
            paint.color = Color.parseColor("#FFD54F")
            c.drawRect(rect.left, rect.centerY() - 4f, rect.right, rect.centerY() + 4f, paint)
        }

        // --- выход (дверь с фонарём) ---
        paint.color = Color.parseColor("#6A1B9A")
        val ex = Level1.exit.x * t - camX
        val ey = Level1.exit.y * t - camY
        rect.set(ex, ey - t, ex + t, ey)
        c.drawRect(rect, paint)
        paint.color = Color.parseColor("#FFC107")
        c.drawCircle(ex + t / 2f, ey - t / 2f, t * 0.25f, paint)
    }

    /** Фон: ночное небо и силуэты башен. */
    private fun drawBackground(c: Canvas, camX: Float) {
        paint.color = Color.parseColor("#1A237E")
        c.drawRect(0f, 0f, c.width.toFloat(), c.height.toFloat(), paint)

        paint.color = Color.parseColor("#283593")
        var i = 0
        while (i * t * 2 < c.width * 2) {
            val x = i * t * 2 - (camX * 0.3f % (t * 2))
            c.drawRect(x, c.height * 0.55f, x + t * 0.8f, c.height.toFloat(), paint)
            i++
        }
    }
}
