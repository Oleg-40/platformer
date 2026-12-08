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

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true          // субпиксельная точность — буквы без «лесенки»
        isLinearText = true
        typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.MONOSPACE,
            android.graphics.Typeface.BOLD
        )
        textSkewX = 0f
    }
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
    private var airJumps = 0          // сколько прыжков сделано с земли (0 — на земле, 1 — один в воздухе)
    private var facing = 1
    private var sliding = false
    private var slideMs = 0f
    private var animT = 0f
    private var airJumpFx = 0f      // 1 → 0, облачко от двойного прыжка
    private var shootTimer = 0f
    private var invulnMs = 0f
    private var hp = 100f

    // ── мир ──
    private var camX = 0f
    private var levelW = 0f
    private var level = 1
    private var maxUnlocked = 1        // до какого уровня честно дошёл игрок
    private val totalLevels = 72
    private val summerEnd = 5
    private val winterEnd = 12
    private val desertEnd = 18
    private val caveEnd = 24
    private val volcanoEnd = 30
    private val mineEnd = 36
    private val swampEnd = 42
    private val riverEnd = 48
    private val beachEnd = 54
    private val forestEnd = 60
    private val siteEnd = 66
    private val iceEnd = 72
    private var plats = mutableListOf<Plat>()
    private var spikes = mutableListOf<Spike>()
    private var gasPipes = mutableListOf<GasPipe>()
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
    private class GasPipe(val x: Float, val w: Float) {
        var timer = 2.0f          // сколько до выброса
        var burst = 0f            // сколько ещё длится выброс
        val per = 3.2f            // период
    }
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
        var kind = 0               // 0 — краб, 1 — снеговик, 2 — волк, 3 — паук, 4 — голем, 5 — крокодил, 6 — щука, 7 — крот, 8 — медведь, 9 — скорпион, 10 — комар, 11 — экскаватор, 12 — барс
        var throwCd = 2.2f
        var throwWind = 0f
        var panSwing = 0f
        var charge2 = 0f
        var snowballs = mutableListOf<Tentacle>()
        var digT = 0f              // крот: таймер под землёй
        var buried = false         // крот скрыт под землёй
        var rising = 0f            // крот выныривает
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
            KIND_ANT -> 1; KIND_BAT -> 1
            KIND_FIREBUG -> 2; KIND_LAVASLIME -> 3; KIND_SPARK -> 1
            KIND_WHITERAT -> 2; KIND_GASBLOW -> 1
            KIND_FROG -> 2; KIND_LEECH -> 2; KIND_MOSQUITO -> 1
            KIND_FISH -> 1; KIND_HEDGEHOG -> 2; KIND_PIKE_SMALL -> 2
            KIND_JELLY -> 2; KIND_URCHIN -> 3; KIND_GULL -> 1
            KIND_WOLF_SMALL -> 2; KIND_BOAR -> 3; KIND_OWL -> 1
            KIND_WELDER -> 2; KIND_DRONE -> 1; KIND_BARREL -> 3
            KIND_SEAL -> 3; KIND_ICEBUG -> 2; KIND_SNOWOWL -> 1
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
        airJumps = 0
        facing = 1

        plats.clear(); spikes.clear(); coins.clear(); ingots.clear(); gasPipes.clear()
        enemies.clear(); heroBullets.clear(); enemyBullets.clear()

        levelMeters = 800f          // все уровни одной длины
        // 1 метр ≈ 2.2 * px, чтобы 300 м давали ощутимый путь
        levelW = levelMeters * px * 2.2f

        if (lvl == 5 || lvl == 12 || lvl == 18 || lvl == 24 || lvl == 30 || lvl == 36 || lvl == 42 || lvl == 48 || lvl == 54 || lvl == 60 || lvl == 66 || lvl == 72) {
            buildBossLevel()
        } else {
            buildRunLevel(lvl)
        }

        buildButtons()
        running = true
        lastTick = System.nanoTime()
        invalidate()
    }

    // 0 — лето, 1 — зима, 2 — пустыня, 3 — пещера, 4 — вулкан, 5 — шахта, 6 — болото, 7 — река, 8 — пляж, 9 — тёмный лес, 10 — стройка, 11 — ледяные пещеры
    private fun worldOf(lvl: Int): Int = when {
        lvl <= summerEnd -> 0
        lvl <= winterEnd -> 1
        lvl <= desertEnd -> 2
        lvl <= caveEnd -> 3
        lvl <= volcanoEnd -> 4
        lvl <= mineEnd -> 5
        lvl <= swampEnd -> 6
        lvl <= riverEnd -> 7
        lvl <= beachEnd -> 8
        lvl <= forestEnd -> 9
        lvl <= siteEnd -> 10
        else -> 11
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

        // газовые трубы в шахте (31-36)
        if (worldOf(lvl) == 5) {
            val pipeCount = 3 + (lvl - 31)
            for (i in 1..pipeCount) {
                val fx = 0.10f + i * (0.80f / (pipeCount + 1))
                gasPipes.add(GasPipe(levelW * fx, px * 7f).also { it.timer = 1.2f + i * 0.7f })
            }
        }

        // огненные валуны в вулкане (25-30)
        if (worldOf(lvl) == 4) {
            val rockCount = 6 + (lvl - 25) * 2
            for (i in 1..rockCount) {
                val fx = i.toFloat() / (rockCount + 1)
                plats.add(Plat(levelW * fx, groundY - px * 9f, px * 11f, px * 9f))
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
                // пустыня: кактус на ногах, змея, волк, паук
                2 -> when (i % 3) {
                    0 -> KIND_CACTUS
                    1 -> KIND_SPIDER
                    else -> KIND_DOG
                }
                // пещера: муравьи ползут, слизни прыгают, летучие мыши летят сверху
                3 -> when (i % 3) {
                    0 -> KIND_ANT
                    1 -> KIND_SLIME
                    else -> KIND_BAT
                }
                // вулкан: огненный жук, лавовый слизень, летящая искра
                4 -> when (i % 3) {
                    0 -> KIND_FIREBUG
                    1 -> KIND_LAVASLIME
                    else -> KIND_SPARK
                }
                // шахта: белые крысы и газовые пузыри
                5 -> when (i % 3) {
                    0 -> KIND_WHITERAT
                    1 -> KIND_WHITERAT
                    else -> KIND_GASBLOW
                }
                // болото: лягушка, пиявка, комар
                6 -> when (i % 3) {
                    0 -> KIND_FROG
                    1 -> KIND_LEECH
                    else -> KIND_MOSQUITO
                }
                // река: рыба, ёж, маленькая щука
                7 -> when (i % 3) {
                    0 -> KIND_FISH
                    1 -> KIND_HEDGEHOG
                    else -> KIND_PIKE_SMALL
                }
                // пляж: медуза, морской ёж, чайка
                8 -> when (i % 3) {
                    0 -> KIND_JELLY
                    1 -> KIND_URCHIN
                    else -> KIND_GULL
                }
                // лес: волк, кабан, филин
                9 -> when (i % 3) {
                    0 -> KIND_WOLF_SMALL
                    1 -> KIND_BOAR
                    else -> KIND_OWL
                }
                // стройка: робот-сварщик, дрон, катящаяся бочка
                10 -> when (i % 3) {
                    0 -> KIND_WELDER
                    1 -> KIND_DRONE
                    else -> KIND_BARREL
                }
                // ледяные пещеры: тюлень, ледяной жук, белая сова
                11 -> when (i % 3) {
                    0 -> KIND_SEAL
                    1 -> KIND_ICEBUG
                    else -> KIND_SNOWOWL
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
            val ey = if (kind == KIND_FLYER || kind == KIND_BAT || kind == KIND_SPARK || kind == KIND_MOSQUITO || kind == KIND_GULL || kind == KIND_OWL || kind == KIND_DRONE || kind == KIND_SNOWOWL) h * 0.30f else groundY - eh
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
            val ey = if (kind == KIND_FLYER || kind == KIND_BAT || kind == KIND_SPARK || kind == KIND_MOSQUITO || kind == KIND_GULL || kind == KIND_OWL || kind == KIND_DRONE || kind == KIND_SNOWOWL) h * 0.30f else groundY - eh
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
        if (airJumpFx > 0f) airJumpFx = max(0f, airJumpFx - dt * 2.6f)
        if (invulnMs > 0f) invulnMs -= dt * 1000f
        if (shootTimer > 0f) shootTimer -= dt

        if (won) { invalidate(); return }

        // на мосту включается битва с боссом — но только если собраны 3 слитка
        if (!bossMode && !won && (level == 18 || level == 24 || level == 30 || level == 36 || level == 42 || level == 48 || level == 54 || level == 60 || level == 66 || level == 72) && hx >= bridgeStart - px * 4f) {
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
                airJumps = 0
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
                airJumps = 0
            }
        }

        if (hy > h + heroH * 3f) { die(); return }

        for (s in spikes) {
            val sr = RectF(s.x, s.y, s.x + s.w, groundY)
            if (RectF.intersects(rect, sr) && !sliding) { hurt(20f); break }
        }

        if (bossMode) updateBoss(dt, rect) else updateEnemies(dt, rect)
        updateGasPipes(dt, rect)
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
            level == 5 -> 8       // медведь в летнем лесу
            level == 12 -> 1      // снеговик
            level == 18 -> 9      // скорпион в пустыне
            level == 24 -> 3      // паук в пещере
            level == 30 -> 4      // огненный голем в вулкане
            level == 36 -> 7      // гигантский крот в шахте
            level == 42 -> 10     // комар в болоте
            level == 48 -> 6      // щука в реке
            level == 54 -> 0      // краб на пляже
            level == 60 -> 2      // волк в тёмном лесу
            level == 66 -> 11     // экскаватор на стройке
            level == 72 -> 12     // снежный барс в ледяных пещерах
            else -> 0
        }
        b.ww = when (b.kind) {
            1 -> px * 15f; 3 -> px * 20f; 4 -> px * 22f; 5 -> px * 28f
            6 -> px * 30f; 7 -> px * 24f; 8 -> px * 24f; 9 -> px * 20f; 10 -> px * 22f
            11 -> px * 30f; 12 -> px * 24f
            else -> px * 18f
        }
        b.hh = when (b.kind) {
            1 -> px * 20f; 3 -> px * 17f; 4 -> px * 26f; 5 -> px * 14f
            6 -> px * 12f; 7 -> px * 18f; 8 -> px * 24f; 9 -> px * 16f; 10 -> px * 16f
            11 -> px * 20f; 12 -> px * 18f
            else -> px * 16f
        }
        b.baseY = groundY - b.hh
        b.y = b.baseY
        boss = b
    }

    private fun heroXFor(b: Boss): Float = hx + heroW / 2f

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

        // ── снежный барс: кружит и делает рывок с ударом лапой ──
        if (b.kind == 12) {
            b.throwCd -= dt
            if (b.throwWind > 0f) b.throwWind -= dt

            if (b.throwWind > 0f) {
                // рывок вперёд
                val k = 1f - b.throwWind / 0.7f
                val speed = px * (2.2f + k * 6.5f)
                b.x += b.dir * speed
                if (b.x < bridgeStart + px * 8f) { b.x = bridgeStart + px * 8f; b.dir = 1 }
                if (b.x > bridgeEnd - b.ww - px * 8f) { b.x = bridgeEnd - b.ww - px * 8f; b.dir = -1 }
                // удар лапой на пике рывка
                if (b.throwWind < 0.46f && b.throwWind > 0.36f) {
                    val hitBox = RectF(b.x - px * 6f, b.y + b.hh * 0.2f, b.x + b.ww + px * 6f, groundY)
                    if (RectF.intersects(heroRect, hitBox)) hurt(24f)
                }
            } else {
                b.throwCd -= 0f
                if (b.throwCd <= 0f) {
                    b.dir = if (hx + heroW / 2f > b.x + b.ww / 2f) 1 else -1
                    b.throwWind = 0.7f
                    b.throwCd = 2.6f
                } else {
                    // кружит вокруг игрока, держа дистанцию
                    val toward = if (hx + heroW / 2f > b.x + b.ww / 2f) 1 else -1
                    b.dir = toward
                    b.x += b.dir * px * 0.45f
                    if (b.x < bridgeStart + px * 10f) { b.x = bridgeStart + px * 10f; b.dir = 1 }
                    if (b.x > bridgeEnd - b.ww - px * 10f) { b.x = bridgeEnd - b.ww - px * 10f; b.dir = -1 }
                }
            }
            b.y = b.baseY
        }

        // ── экскаватор: бьёт ковшом сверху и сносит разворотом ──
        if (b.kind == 11) {
            b.throwCd -= dt
            if (b.throwWind > 0f) b.throwWind -= dt

            if (b.throwCd <= 0f && b.throwWind <= 0f) {
                b.throwCd = 2.4f
                b.throwWind = 0.8f
            }
            // ковш опускается: удар в конце замаха
            if (b.throwWind < 0.30f && b.throwWind > 0.20f) {
                val bucketX = b.x + b.ww * 0.5f + (if (b.dir > 0) px * 16f else -px * 16f)
                val hitBox = RectF(
                    min(bucketX, b.x + b.ww * 0.5f) - px * 10f, b.y + b.hh * 0.10f,
                    max(bucketX, b.x + b.ww * 0.5f) + px * 10f, groundY + px * 2f
                )
                if (RectF.intersects(heroRect, hitBox)) hurt(22f)
            }

            // разворот корпуса: сносит по сторонам
            b.tentCd -= dt
            if (b.tentCd <= 0f) {
                b.tentCd = 5.5f
                val sideBox = RectF(b.x - px * 20f, b.y + b.hh * 0.55f, b.x + b.ww + px * 20f, groundY)
                if (RectF.intersects(heroRect, sideBox)) hurt(16f)
            }

            // медленно едет по мосту
            val toward = if (hx + heroW / 2f > b.x + b.ww / 2f) 1 else -1
            b.dir = toward
            b.x += b.dir * px * 0.30f
            if (b.x < bridgeStart + px * 10f) b.x = bridgeStart + px * 10f
            if (b.x > bridgeEnd - b.ww - px * 10f) b.x = bridgeEnd - b.ww - px * 10f
        }

        // ── медведь: встаёт на дыбы и бьёт лапами ──
        if (b.kind == 8) {
            b.throwCd -= dt
            if (b.throwWind > 0f) b.throwWind -= dt
            val toward = if (hx + heroW / 2f > b.x + b.ww / 2f) 1 else -1
            b.dir = toward
            // идёт к игроку
            if (b.throwWind <= 0f) b.x += b.dir * px * 0.55f
            if (b.x < bridgeStart + px * 6f) b.x = bridgeStart + px * 6f
            if (b.x > bridgeEnd - b.ww - px * 6f) b.x = bridgeEnd - b.ww - px * 6f

            if (b.throwCd <= 0f && b.throwWind <= 0f) {
                val dx = abs((hx + heroW / 2f) - (b.x + b.ww / 2f))
                if (dx < px * 26f) {
                    b.throwCd = 2.6f
                    b.throwWind = 0.7f
                } else {
                    b.throwCd = 0.4f
                }
            }
            // удар в момент опускания лап
            if (b.throwWind < 0.45f && b.throwWind > 0.36f) {
                val hitBox = RectF(
                    b.x - px * 8f, b.y + b.hh * 0.30f,
                    b.x + b.ww + px * 8f, b.y + b.hh * 1.1f
                )
                if (RectF.intersects(heroRect, hitBox)) hurt(20f)
            }
        }

        // ── скорпион: бьёт хвостом по дуге ──
        if (b.kind == 9) {
            b.throwCd -= dt
            if (b.throwWind > 0f) b.throwWind -= dt
            b.x += b.dir * px * 0.4f
            if (b.x < bridgeStart + px * 8f) { b.x = bridgeStart + px * 8f; b.dir = 1 }
            if (b.x > bridgeEnd - b.ww - px * 2f) { b.x = bridgeEnd - b.ww - px * 2f; b.dir = -1 }

            if (b.throwCd <= 0f && b.throwWind <= 0f) {
                val dx = abs((hx + heroW / 2f) - (b.x + b.ww / 2f))
                b.throwCd = if (dx < px * 30f) 2.2f else 0.5f
                if (dx < px * 30f) b.throwWind = 0.6f
            }
            // жало бьёт в момент замаха
            if (b.throwWind < 0.5f && b.throwWind > 0.42f) {
                val tailX = b.x + b.ww * 0.5f + (if (b.dir > 0) px * 12f else -px * 12f)
                val hitBox = RectF(
                    min(tailX, b.x + b.ww * 0.5f) - px * 7f, b.y - px * 4f,
                    max(tailX, b.x + b.ww * 0.5f) + px * 7f, b.y + b.hh * 0.8f
                )
                if (RectF.intersects(heroRect, hitBox)) hurt(22f)
            }
            // и стреляет песком в стороны
            b.tentCd -= dt
            if (b.tentCd <= 0f) {
                b.tentCd = 2.8f
                val sx = b.x + b.ww * 0.5f
                val sy = b.y + b.hh * 0.35f
                for (k in -1..1) {
                    enemyBullets.add(Bullet(sx, sy, k * bulletSpeed * 0.42f, -bulletSpeed * 0.30f, false))
                }
            }
        }

        // ── комар: висит над водой и бьёт хоботком сверху ──
        if (b.kind == 10) {
            b.phase += dt
            b.throwCd -= dt
            if (b.throwWind > 0f) b.throwWind -= dt
            // резкие перелёты к игроку
            val tx = (hx + heroW / 2f).coerceIn(bridgeStart + px * 8f, bridgeEnd - px * 8f)
            b.x += (tx - (b.x + b.ww / 2f)) * min(1f, dt * 1.1f)
            b.y = b.baseY - px * 10f + sin(b.phase * 3.2f) * px * 5f

            if (b.throwCd <= 0f && b.throwWind <= 0f) {
                b.throwCd = 1.8f + rnd.nextFloat() * 0.5f
                b.throwWind = 0.5f
            }
            // укол хоботком
            if (b.throwWind < 0.42f && b.throwWind > 0.34f) {
                val hitBox = RectF(
                    b.x + b.ww * 0.30f, b.y + b.hh * 0.5f,
                    b.x + b.ww * 0.70f, groundY + px * 2f
                )
                if (RectF.intersects(heroRect, hitBox)) hurt(15f)
            }
        }

        // ── крот: уходит под землю и выныривает под игроком ──
        if (b.kind == 7) {
            if (b.rising > 0f) {
                // выныривание: поднимается и бьёт
                b.rising -= dt
                b.buried = false
                val k = (1f - b.rising / 0.55f).coerceIn(0f, 1f)
                b.y = b.baseY + (1f - k) * b.hh * 0.9f
                // удар в момент появления
                if (b.rising < 0.42f && b.rising > 0.34f) {
                    val hitBox = RectF(
                        b.x - px * 5f, b.y,
                        b.x + b.ww + px * 5f, b.y + b.hh
                    )
                    if (RectF.intersects(heroRect, hitBox)) hurt(18f)
                }
                if (b.rising <= 0f) { b.y = b.baseY; b.digT = 1.5f + rnd.nextFloat() * 0.8f }
            } else {
                b.digT -= dt
                if (!b.buried) {
                    // сидит на поверхности и подрагивает
                    b.y = b.baseY + sin(b.phase * 9f) * px * 0.8f
                    // медленно идёт к игроку
                    val toward = if (hx + heroW / 2f > b.x + b.ww / 2f) 1 else -1
                    b.dir = toward
                    b.x += b.dir * px * 0.35f
                    if (b.x < bridgeStart + px * 6f) b.x = bridgeStart + px * 6f
                    if (b.x > bridgeEnd - b.ww - px * 6f) b.x = bridgeEnd - b.ww - px * 6f
                }
                if (b.digT <= 0f) {
                    if (b.buried) {
                        // выныривает ПОД игроком
                        b.x = (hx + heroW / 2f - b.ww / 2f)
                            .coerceIn(bridgeStart + px * 4f, bridgeEnd - b.ww - px * 4f)
                        b.rising = 0.55f
                        b.buried = false
                    } else {
                        // уходит под землю
                        b.buried = true
                        b.digT = 1.2f + rnd.nextFloat() * 0.6f
                    }
                }
            }
        }

        // ── крокодил: разевает пасть и плюёт зелёными слюнями ──
        if (b.kind == 5) {
            b.throwCd -= dt
            if (b.throwWind > 0f) b.throwWind -= dt
            if (b.throwCd <= 0f && b.throwWind <= 0f) {
                b.throwCd = 2.2f + rnd.nextFloat() * 0.7f
                b.throwWind = 0.6f
            }
            // момент выстрела — пасть распахнута
            if (b.throwWind <= 0f && b.throwCd > 2.0f) {
                val sx = b.x + b.ww * (if (heroXFor(b) > b.x) 0.92f else 0.08f)
                val sy = b.y + b.hh * 0.30f
                val dx = (hx + heroW / 2f) - sx
                val dy = (hy + heroH / 2f) - sy
                val len = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                // три плевка веером
                for (k in -1..1) {
                    val ang = k * 0.18f
                    val ca = kotlin.math.cos(ang); val sa = kotlin.math.sin(ang)
                    val nx = dx / len * ca - dy / len * sa
                    val ny = dx / len * sa + dy / len * ca
                    enemyBullets.add(Bullet(sx, sy, nx * bulletSpeed * 0.6f, ny * bulletSpeed * 0.6f, false, 2.6f))
                }
                b.throwWind = -0.06f
            }
            if (b.throwWind < -0.05f) b.throwWind = 0f
        }

        // ── голем: швыряет огненные камни ──
        if (b.kind == 4) {
            b.throwCd -= dt
            if (b.throwWind > 0f) b.throwWind -= dt
            if (b.throwCd <= 0f && b.throwWind <= 0f) {
                b.throwCd = 2.0f + rnd.nextFloat() * 0.8f
                b.throwWind = 0.5f
            }
            if (b.throwWind <= 0f && b.throwCd > 1.9f) {
                // камень летит по дуге в игрока
                val sx = b.x + b.ww * 0.5f
                val sy = b.y + b.hh * 0.20f
                val dx = (hx + heroW / 2f) - sx
                val dy = (hy + heroH / 2f) - sy
                val len = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                enemyBullets.add(
                    Bullet(sx, sy,
                        dx / len * bulletSpeed * 0.5f,
                        dy / len * bulletSpeed * 0.5f - px * 3f,
                        false, 3.2f)
                )
                b.throwWind = -0.05f
            }
            if (b.throwWind < -0.04f) b.throwWind = 0f

            // тяжело топает на месте
            b.y = b.baseY + abs(sin(b.phase * 3f)) * px * 1.5f
        }

        // ── паук: кидает паутинные нити ──
        if (b.kind == 3) {
            b.throwCd -= dt
            if (b.throwWind > 0f) b.throwWind -= dt
            if (b.throwCd <= 0f && b.throwWind <= 0f) {
                b.throwCd = 1.5f + rnd.nextFloat() * 0.6f
                b.throwWind = 0.35f
            }
            if (b.throwWind <= 0f && b.throwWind > -0.05f && b.throwCd > 1.4f) {
                // три нити веером в сторону героя
                val sx = b.x + b.ww * 0.5f
                val sy = b.y + b.hh * 0.55f
                val dx = (hx + heroW / 2f) - sx
                val dy = (hy + heroH / 2f) - sy
                val len = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                for (k in -1..1) {
                    val ang = k * 0.16f
                    val ca = kotlin.math.cos(ang); val sa = kotlin.math.sin(ang)
                    val nx = dx / len * ca - dy / len * sa
                    val ny = dx / len * sa + dy / len * ca
                    enemyBullets.add(Bullet(sx, sy, nx * bulletSpeed * 0.55f, ny * bulletSpeed * 0.55f, false, 2.8f))
                }
                b.throwWind = -0.06f
            }
            if (b.throwWind < -0.05f) b.throwWind = 0f

            // паук покачивается на паутине вверх-вниз
            b.y = b.baseY + sin(b.phase * 2.2f) * px * 3f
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

    // ─────────────── газовые трубы ───────────────
    private fun updateGasPipes(dt: Float, heroRect: RectF) {
        for (p in gasPipes) {
            p.timer -= dt
            if (p.burst > 0f) {
                p.burst -= dt
                // струя газа вверх: бьёт по игроку, если он стоит рядом
                val cloud = RectF(p.x - px * 5f, h * 0.18f, p.x + p.w + px * 5f, groundY)
                if (RectF.intersects(heroRect, cloud)) hurt(12f)
            }
            if (p.timer <= 0f && p.burst <= 0f) {
                p.burst = 0.9f
                p.timer = p.per
            }
        }
    }

    private fun drawGasPipes(c: Canvas) {
        for (p in gasPipes) {
            // основание трубы
            paint.color = 0xFF4E342E.toInt()
            c.drawRect(p.x, groundY - px * 5f, p.x + p.w, groundY, paint)
            paint.color = 0xFF6D4C41.toInt()
            c.drawRect(p.x + px, groundY - px * 4f, p.x + p.w - px, groundY, paint)
            // фланец
            paint.color = 0xFF795548.toInt()
            c.drawRect(p.x - px * 1.5f, groundY - px * 6f, p.x + p.w + px * 1.5f, groundY - px * 4f, paint)

            // предупреждающая подсветка перед выбросом
            if (p.timer < 1.0f) {
                val blink = if (((p.timer * 8).toInt() % 2) == 0) 0xAAFF3D00.toInt() else 0x33FF3D00
                paint.color = blink
                c.drawRect(p.x - px * 2f, groundY - px * 7f, p.x + p.w + px * 2f, groundY - px * 5f, paint)
            }

            // струя
            if (p.burst > 0f) {
                val k = (p.burst / 0.9f).coerceIn(0f, 1f)
                paint.color = (0x55 + (k * 0x55).toInt() shl 24) or 0x9CCC65
                c.drawRect(p.x - px * 4f, h * 0.20f, p.x + p.w + px * 4f, groundY, paint)
                paint.color = (0x88 + (k * 0x44).toInt() shl 24) or 0xC5E1A5
                c.drawRect(p.x - px * 1.5f, h * 0.24f, p.x + p.w + px * 1.5f, groundY, paint)
                // клубы
                for (k2 in 0 until 5) {
                    val cyy = groundY - px * (6f + k2 * 9f) - (1f - k) * px * 8f
                    val wobb = sin(animT * 6f + k2) * px * 2f
                    paint.color = 0x66AED581
                    c.drawCircle(p.x + p.w / 2f + wobb, cyy, px * (5f + k2), paint)
                }
            }
        }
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

                KIND_ANT -> {
                    // муравей: быстро ползёт по своему участку
                    e.x += e.dir * px * 0.9f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY
                }

                KIND_BAT -> {
                    // мышь: рваный полёт по синусоиде под сводом
                    e.phase += dt
                    e.x += e.dir * px * 0.8f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY + sin(e.phase * 5.5f) * px * 4f
                }

                KIND_FIREBUG -> {
                    // жук: ползёт и разбрасывает одиночные искры вверх
                    e.x += e.dir * px * 0.55f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 2.6f
                        enemyBullets.add(Bullet(e.x + e.ww / 2f, e.y, 0f, -bulletSpeed * 0.5f, false))
                    }
                }

                KIND_LAVASLIME -> {
                    // лавовый слизень: ползёт медленно, стреляет каплями по сторонам
                    e.x += e.dir * px * 0.15f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 2.4f
                        val cx = e.x + e.ww / 2f
                        val cy = e.y + e.hh * 0.3f
                        enemyBullets.add(Bullet(cx, cy, -bulletSpeed * 0.4f, -bulletSpeed * 0.4f, false))
                        enemyBullets.add(Bullet(cx, cy, bulletSpeed * 0.4f, -bulletSpeed * 0.4f, false))
                    }
                }

                KIND_SPARK -> {
                    // искра: носится под сводом зигзагом
                    e.phase += dt
                    e.x += e.dir * px * 0.95f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY + sin(e.phase * 6.5f) * px * 5f
                }

                KIND_WHITERAT -> {
                    // крыса: короткие перебежки и остановки
                    e.phase += dt
                    val run = sin(e.phase * 3.2f) > -0.35f
                    if (run) e.x += e.dir * px * 1.15f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY
                    // раз в пару секунд прыгает на игрока
                    e.cd -= dt
                    if (e.cd <= 0f && abs((hx + heroW / 2f) - (e.x + e.ww / 2f)) < px * 20f) {
                        e.cd = 2.8f
                        e.y = e.baseY - px * 6f
                    }
                    if (e.y < e.baseY) e.y = min(e.baseY, e.y + px * 22f * dt)
                }

                KIND_GASBLOW -> {
                    // газовый пузырь на трубе: набухает и лопается
                    e.phase += dt
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 2.4f
                        e.phase = 0f
                        // облако газа в стороны
                        enemyBullets.add(Bullet(e.x + e.ww / 2f, e.y + e.hh * 0.3f, 0f, -bulletSpeed * 0.45f, false))
                        enemyBullets.add(Bullet(e.x + e.ww / 2f, e.y + e.hh * 0.3f, -bulletSpeed * 0.30f, -bulletSpeed * 0.35f, false))
                        enemyBullets.add(Bullet(e.x + e.ww / 2f, e.y + e.hh * 0.3f, bulletSpeed * 0.30f, -bulletSpeed * 0.35f, false))
                    }
                }

                KIND_FROG -> {
                    // лягушка: скачет и плюёт
                    e.phase += dt
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 2.0f
                        enemyBullets.add(Bullet(e.x + e.ww / 2f, e.y + e.hh * 0.35f,
                            (if ((hx) > e.x) 1f else -1f) * bulletSpeed * 0.5f, -bulletSpeed * 0.32f, false))
                    }
                    if (e.y < e.baseY) {
                        e.y = min(e.baseY, e.y + px * 26f * dt)
                    } else if (sin(e.phase * 2.6f) > 0.92f) {
                        e.y = e.baseY - px * 7f
                        e.x += e.dir * px * 4f
                        if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                        if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    }
                }

                KIND_LEECH -> {
                    // пиявка: медленно тянется по дну
                    e.x += e.dir * px * 0.35f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY
                }

                KIND_MOSQUITO -> {
                    // комар: мелко дрожит в воздухе, при подходе бросается на игрока
                    e.phase += dt
                    val dist = abs((hx + heroW / 2f) - (e.x + e.ww / 2f))
                    if (dist < px * 26f) {
                        val dx = (hx + heroW / 2f) - (e.x + e.ww / 2f)
                        val dy = (hy + heroH / 2f) - (e.y + e.hh / 2f)
                        val len = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                        e.x += dx / len * px * 1.6f
                        e.y += dy / len * px * 1.6f
                    } else {
                        e.x += e.dir * px * 0.6f
                        if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                        if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                        e.y = e.baseY + sin(e.phase * 7f) * px * 3f
                    }
                }

                KIND_FISH -> {
                    // рыба: выпрыгивает из воды по дуге
                    e.phase += dt
                    if (e.y < e.baseY) {
                        e.y = min(e.baseY, e.y + px * 30f * dt)
                        e.x += e.dir * px * 0.5f
                    } else if (sin(e.phase * 1.9f) > 0.94f) {
                        e.y = e.baseY - px * 16f
                        e.x += e.dir * px * 6f
                        if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                        if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    }
                }

                KIND_HEDGEHOG -> {
                    // ёж: катится клубком в сторону игрока
                    e.x += e.dir * px * 1.0f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY
                }

                KIND_PIKE_SMALL -> {
                    // щучка: выпрыгивает из воды и кусает
                    e.phase += dt
                    if (e.y < e.baseY) {
                        e.y = min(e.baseY, e.y + px * 28f * dt)
                        e.x += e.dir * px * 1.2f
                    } else if (sin(e.phase * 2.4f) > 0.90f) {
                        e.y = e.baseY - px * 12f
                        e.x += e.dir * px * 8f
                        if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                        if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    }
                }

                KIND_JELLY -> {
                    // медуза: плавает вверх-вниз
                    e.phase += dt
                    e.x += e.dir * px * 0.35f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY + sin(e.phase * 1.8f) * px * 7f
                }

                KIND_URCHIN -> {
                    // морской ёж: медленно катится, колючий
                    e.x += e.dir * px * 0.55f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY
                }

                KIND_GULL -> {
                    // чайка: кружит и пикирует на игрока
                    e.phase += dt
                    e.x += e.dir * px * 0.7f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 3.2f
                        if (abs((hx + heroW / 2f) - (e.x + e.ww / 2f)) < px * 24f) {
                            e.y = e.baseY + px * 14f
                        }
                    }
                    if (e.y > e.baseY) e.y = max(e.baseY, e.y - px * 22f * dt)
                }

                KIND_WOLF_SMALL -> {
                    // волк: сидит, срывается и бежит
                    e.phase += dt
                    val dist = abs((hx + heroW / 2f) - (e.x + e.ww / 2f))
                    if (dist < px * 30f) {
                        val toward = if (hx + heroW / 2f > e.x + e.ww / 2f) 1 else -1
                        e.dir = toward
                        e.x += e.dir * px * 1.3f
                        if (e.x < e.minX) e.x = e.minX
                        if (e.x > e.maxX) e.x = e.maxX
                    } else {
                        e.x += e.dir * px * 0.3f
                        if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                        if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    }
                    e.y = e.baseY
                }

                KIND_BOAR -> {
                    // кабан: разгоняется и не сворачивает
                    e.phase += dt
                    e.dir = if (hx + heroW / 2f > e.x + e.ww / 2f) 1 else -1
                    e.x += e.dir * px * (0.9f + min(1f, e.phase * 0.3f) * 1.4f)
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1; e.phase = 0f }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1; e.phase = 0f }
                    e.y = e.baseY
                }

                KIND_OWL -> {
                    // филин: падает сверху
                    e.phase += dt
                    e.x += e.dir * px * 0.55f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 3.0f
                        if (abs((hx + heroW / 2f) - (e.x + e.ww / 2f)) < px * 22f) e.y = e.baseY + px * 16f
                    }
                    if (e.y > e.baseY) e.y = max(e.baseY, e.y - px * 20f * dt)
                }

                KIND_WELDER -> {
                    // робот-сварщик: стоит и бьёт искрами в игрока
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 2.3f
                        val dx = (hx + heroW / 2f) - (e.x + e.ww / 2f)
                        val dy = (hy + heroH / 2f) - (e.y + e.hh * 0.4f)
                        val len = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                        for (k in -1..1) {
                            val ang = k * 0.20f
                            val ca = kotlin.math.cos(ang); val sa = kotlin.math.sin(ang)
                            enemyBullets.add(Bullet(e.x + e.ww / 2f, e.y + e.hh * 0.4f,
                                (dx / len * ca - dy / len * sa) * bulletSpeed * 0.5f,
                                (dx / len * sa + dy / len * ca) * bulletSpeed * 0.5f, false))
                        }
                    }
                }

                KIND_DRONE -> {
                    // дрон: висит и сбрасывает груз
                    e.phase += dt
                    e.x += e.dir * px * 0.7f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY + sin(e.phase * 2.2f) * px * 4f
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 3.4f
                        enemyBullets.add(Bullet(e.x + e.ww / 2f, e.y + e.hh, 0f, bulletSpeed * 0.45f, false))
                    }
                }

                KIND_BARREL -> {
                    // бочка: катится по земле
                    e.x += e.dir * px * 0.95f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.y = e.baseY
                }

                KIND_SEAL -> {
                    // тюлень: разгоняется и скользит
                    e.phase += dt
                    e.x += e.dir * px * (0.5f + min(1f, e.phase * 0.25f) * 1.3f)
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1; e.phase = 0f }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1; e.phase = 0f }
                    e.y = e.baseY
                }

                KIND_ICEBUG -> {
                    // ледяной жук: ползёт и стреляет осколками
                    e.x += e.dir * px * 0.45f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 2.4f
                        val dx = (hx + heroW / 2f) - (e.x + e.ww / 2f)
                        val dy = (hy + heroH / 2f) - (e.y + e.hh * 0.4f)
                        val len = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
                        enemyBullets.add(Bullet(e.x + e.ww / 2f, e.y + e.hh * 0.4f,
                            dx / len * bulletSpeed * 0.55f, dy / len * bulletSpeed * 0.55f, false))
                    }
                }

                KIND_SNOWOWL -> {
                    // белая сова: кружит и пикирует
                    e.phase += dt
                    e.x += e.dir * px * 0.62f
                    if (e.x < e.minX) { e.x = e.minX; e.dir = 1 }
                    if (e.x > e.maxX) { e.x = e.maxX; e.dir = -1 }
                    e.cd -= dt
                    if (e.cd <= 0f) {
                        e.cd = 3.0f
                        if (abs((hx + heroW / 2f) - (e.x + e.ww / 2f)) < px * 24f) e.y = e.baseY + px * 16f
                    }
                    if (e.y > e.baseY) e.y = max(e.baseY, e.y - px * 20f * dt)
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
                            KIND_ANT, KIND_BAT -> 10f
                            KIND_FIREBUG, KIND_SPARK -> 12f
                            KIND_LAVASLIME -> 22f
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
        val m = b * 0.035f
        // крупные кнопки: 22% от базы вместо 15%
        val size = b * 0.220f
        val y = h - size - b * 0.040f
        btnLeft = RectF(m, y, m + size, y + size)
        btnRight = RectF(m + size + m * 0.7f, y, m + size * 2f + m * 0.7f, y + size)
        // прыжок и стрельба — крупно, в правом нижнем углу
        btnJump = RectF(w - m - size, y - size * 0.95f, w - m, y + size * 0.05f)
        btnShoot = RectF(w - m - size * 2f - m * 0.7f, y - size * 0.95f, w - m - size - m * 0.7f, y + size * 0.05f)
        btnSlide = RectF()
    }

    private fun inRect(r: RectF, x: Float, y: Float) =
        r.width() > 0f && r.width() <= 0 || (r.width() > 0f && r.contains(x, y))

    // индекс пальца на каждой кнопке — чтобы движение и прыжок работали одновременно
    private var ptrMenu = -1
    private var ptrLeft = -1
    private var ptrRight = -1
    private var ptrJump = -1

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (btnLeft.width() == 0f) buildButtons()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val id = event.getPointerId(idx)
                val x = event.getX(idx)
                val y = event.getY(idx)

                // меню и экраны — только первым пальцем
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    if (showLevels) {
                        mapTouchX = x
                        mapDragged = false
                        ptrMenu = id
                        return true
                    }
                    if (dead) {
                        if (continueBtn.width() > 0f && continueBtn.contains(x, y)) {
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
                        if (restartBtnRect.width() > 0f && restartBtnRect.contains(x, y)) {
                            reset(level)
                            return true
                        }
                        if (inRect(btnLeft, x, y) || inRect(btnRight, x, y)) {
                            showLevels = true
                            return true
                        }
                        reset(level)
                        return true
                    }
                    if (won) {
                        if (tapWinButtons(x, y)) return true
                        reset(level)
                        return true
                    }
                    if (levelBtnRect.contains(x, y)) {
                        showLevels = true
                        return true
                    }
                }

                // игровое управление — каждый палец держит свою кнопку
                if (inRect(btnLeft, x, y)) { ptrLeft = id; holdLeft = true }
                else if (inRect(btnRight, x, y)) { ptrRight = id; holdRight = true }
                else if (inRect(btnJump, x, y)) {
                    ptrJump = id
                    if (onGround) {
                        // первый прыжок с земли
                        hvy = -jumpPower
                        onGround = false
                        airJumps = 1
                    } else if (airJumps < 2) {
                        // второй прыжок в воздухе — чуть слабее первого
                        hvy = -jumpPower * 0.88f
                        airJumps = 2
                        airJumpFx = 1f
                    }
                }
                else if (inRect(btnShoot, x, y)) shoot()
            }

            MotionEvent.ACTION_MOVE -> {
                if (showLevels) {
                    for (i in 0 until event.pointerCount) {
                        if (event.getPointerId(i) == ptrMenu) {
                            val dx = event.getX(i) - mapTouchX
                            if (abs(dx) > px * 3f) mapDragged = true
                            mapScrollX -= dx
                            mapTouchX = event.getX(i)
                        }
                    }
                    return true
                }
                // пересчитываем по всем пальцам: каждый проверяется отдельно
                var l = false
                var r = false
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    val x = event.getX(i)
                    val y = event.getY(i)
                    if (id == ptrLeft) l = inRect(btnLeft, x, y)
                    if (id == ptrRight) r = inRect(btnRight, x, y)
                    if (id == ptrJump && !inRect(btnJump, x, y)) ptrJump = -1
                }
                holdLeft = l
                holdRight = r
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = event.getPointerId(event.actionIndex)
                if (showLevels) {
                    if (id == ptrMenu && !mapDragged) {
                        val x = event.getX(event.actionIndex)
                        val y = event.getY(event.actionIndex)
                        for (i in levelButtons.indices) {
                            val rr = levelButtons[i]
                            // попадание с запасом — пальцем в маленький кружок не попасть
                            if (x >= rr.left - px * 4f && x <= rr.right + px * 4f &&
                                y >= rr.top - px * 4f && y <= rr.bottom + px * 4f) {
                                if (i + 1 <= maxUnlocked) {
                                    showLevels = false
                                    setLevel(i + 1)
                                }
                                ptrMenu = -1
                                mapTouchX = -1f
                                return true
                            }
                        }
                    }
                    if (id == ptrMenu) { ptrMenu = -1; mapTouchX = -1f }
                    return true
                }
                if (id == ptrLeft) { ptrLeft = -1; holdLeft = false }
                if (id == ptrRight) { ptrRight = -1; holdRight = false }
                if (id == ptrJump) ptrJump = -1
            }

            MotionEvent.ACTION_CANCEL -> {
                mapTouchX = -1f
                ptrLeft = -1; ptrRight = -1; ptrJump = -1
                holdLeft = false; holdRight = false
            }
        }
        return true
    }

    // ─────────────────────── отрисовка (стиль Денди) ───────────────────────
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (w <= 0f) return
        when (worldOf(level)) {
            3 -> drawCave(c)
            4 -> drawVolcano(c)
            5 -> drawMine(c)
            6 -> drawSwamp(c)
            7 -> drawRiver(c)
            8 -> drawBeach(c)
            9 -> drawForest(c)
            10 -> drawSite(c)
            else -> drawSky(c)
        }
        c.save()
        c.translate(-camX, 0f)
        drawGround(c)
        drawPlatforms(c)
        drawSpikes(c)
        drawGasPipes(c)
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

    // ─────────────── фон тёмной пещеры ───────────────
    private fun drawCave(c: Canvas) {
        // глухой чёрный свод
        paint.color = 0xFF07060C.toInt()
        c.drawRect(0f, 0f, w, h, paint)

        // каменные глыбы свода
        paint.color = 0xFF141020.toInt()
        var bx = -((camX * 0.35f) % (px * 26f))
        while (bx < w + px * 26f) {
            c.drawRect(bx, -px * 10f, bx + px * 20f, h * 0.12f, paint)
            c.drawRect(bx + px * 6f, 0f, bx + px * 13f, h * 0.19f, paint)
            bx += px * 26f
        }
        // сталактиты
        paint.color = 0xFF0E0B18.toInt()
        var sx2 = -((camX * 0.55f) % (px * 34f))
        while (sx2 < w + px * 34f) {
            val tip = h * (0.10f + 0.05f * sin(sx2 * 0.02f))
            c.drawRect(sx2, 0f, sx2 + px * 7f, tip, paint)
            sx2 += px * 34f
        }

        // факелы на стенах, привязаны к мировым координатам
        val torchStep = levelW / 6f
        var i = 0
        while (i < 6) {
            val tx = i * torchStep + levelW * 0.05f - camX
            if (tx > -px * 30f && tx < w + px * 30f) {
                drawTorch(c, tx, h * 0.34f)
            }
            i++
        }

        // тёмная вуаль: вокруг героя светлее, края тонут в темноте
        val heroScreen = hx - camX + heroW / 2f
        val heroY = hy + heroH / 2f
        val shader = android.graphics.RadialGradient(
            heroScreen, heroY, w * 0.62f,
            intArrayOf(0x00000000, 0x44000000.toInt(), 0xCC000000.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = shader
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }

    private fun drawTorch(c: Canvas, x: Float, y: Float) {
        // крепление
        paint.color = 0xFF3E2723.toInt()
        c.drawRect(x - px * 0.9f, y, x + px * 0.9f, y + px * 9f, paint)
        // пламя: три вложенных круга, дышат по времени
        val flick = 0.85f + 0.15f * sin(animT * 9f + x * 0.05f)
        paint.color = 0x33FF9900
        c.drawCircle(x, y - px * 2f, px * 9f * flick, paint)
        paint.color = 0x88FF8800.toInt()
        c.drawCircle(x, y - px * 2f, px * 5.5f * flick, paint)
        paint.color = 0xCCFFCC33.toInt()
        c.drawCircle(x, y - px * 2.5f, px * 3.2f * flick, paint)
        paint.color = 0xEEFFF3B0.toInt()
        c.drawCircle(x, y - px * 3f, px * 1.5f * flick, paint)
    }

    // ─────────────── фон вулкана ───────────────
    private fun drawVolcano(c: Canvas) {
        // раскалённое небо
        val sh = android.graphics.LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0xFF1A0606.toInt(), 0xFF3D0B0B.toInt(), 0xFF6B1408.toInt(), 0xFF2A0A06.toInt()),
            floatArrayOf(0f, 0.45f, 0.72f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = sh
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // кратер и дым
        val vx = w * 0.72f - (camX * 0.08f) % (w * 1.4f)
        paint.color = 0xFF120404.toInt()
        c.drawRect(vx - w * 0.30f, h * 0.30f, vx + w * 0.30f, h * 0.78f, paint)
        paint.color = 0xFF2A0808.toInt()
        c.drawRect(vx - w * 0.10f, h * 0.36f, vx + w * 0.10f, h * 0.78f, paint)
        // лава в кратере
        paint.color = 0xFFFF6D00.toInt()
        c.drawRect(vx - w * 0.085f, h * 0.36f, vx + w * 0.085f, h * 0.40f, paint)
        paint.color = 0xFFFFC400.toInt()
        c.drawRect(vx - w * 0.05f, h * 0.365f, vx + w * 0.05f, h * 0.385f, paint)

        // дым над вулканом
        paint.color = 0x55202020
        for (i in 0 until 5) {
            val dy = h * 0.30f - i * h * 0.05f
            val dx = vx + sin(animT * 0.6f + i) * w * 0.03f
            c.drawCircle(dx, dy, w * (0.055f + i * 0.012f), paint)
        }

        // лавовые реки по склону
        paint.color = 0xFFFF4500.toInt()
        var ly = h * 0.44f
        var lx = vx - w * 0.06f
        while (ly < h * 0.80f) {
            c.drawRect(lx - w * 0.012f, ly, lx + w * 0.012f, ly + h * 0.035f, paint)
            ly += h * 0.05f
            lx -= w * 0.018f
        }
        paint.color = 0xFFFFB300.toInt()
        var ly2 = h * 0.46f
        var lx2 = vx - w * 0.055f
        while (ly2 < h * 0.78f) {
            c.drawRect(lx2 - w * 0.005f, ly2, lx2 + w * 0.005f, ly2 + h * 0.02f, paint)
            ly2 += h * 0.045f
            lx2 -= w * 0.017f
        }

        // лавовое озеро у горизонта
        paint.color = 0xFFFF5722.toInt()
        c.drawRect(0f, h * 0.755f, w, h * 0.79f, paint)
        paint.color = 0xFFFFC107.toInt()
        c.drawRect(0f, h * 0.765f, w, h * 0.775f, paint)

        // взлетающие искры
        for (i in 0 until 24) {
            val seed = i * 37.7f
            val px2 = (seed * 13f - camX * 0.3f) % w
            val py2 = h * 0.78f - ((animT * 55f + seed * 9f) % (h * 0.45f))
            val sz = px * (0.5f + (i % 3) * 0.35f)
            paint.color = if (i % 2 == 0) 0xFFFFB300.toInt() else 0xFFFF6D00.toInt()
            c.drawCircle(px2, py2, sz, paint)
        }
    }

    // ─────────────── фон шахты ───────────────
    private fun drawMine(c: Canvas) {
        // тёмно-коричневый свод
        paint.color = 0xFF140E0A.toInt()
        c.drawRect(0f, 0f, w, h, paint)

        // кирпичная кладка стен, параллакс
        paint.color = 0xFF2A1C14.toInt()
        val brickW = px * 16f
        val brickH = px * 8f
        var row = 0
        var by = h * 0.04f
        while (by < h * 0.72f) {
            val shift = if (row % 2 == 0) 0f else brickW * 0.5f
            var bx2 = -((camX * 0.25f + shift) % (brickW * 2f))
            while (bx2 < w + brickW) {
                c.drawRect(bx2 + px, by + px, bx2 + brickW - px, by + brickH - px, paint)
                bx2 += brickW
            }
            by += brickH
            row++
        }

        // деревянные балки-опоры
        paint.color = 0xFF4E342E.toInt()
        val beamStep = px * 90f
        var beamX = -((camX * 0.5f) % beamStep)
        while (beamX < w + beamStep) {
            c.drawRect(beamX, h * 0.08f, beamX + px * 6f, h * 0.78f, paint)
            // подкос сверху
            c.drawRect(beamX - px * 10f, h * 0.08f, beamX + px * 16f, h * 0.115f, paint)
            beamX += beamStep
        }

        // рельсы внизу
        paint.color = 0xFF3E2723.toInt()
        c.drawRect(0f, h * 0.745f, w, h * 0.775f, paint)
        paint.color = 0xFF795548.toInt()
        c.drawRect(0f, h * 0.755f, w, h * 0.763f, paint)

        // шахтёрские лампы с тёплым светом
        val lampStep = levelW / 5f
        var li = 0
        while (li < 5) {
            val lx = li * lampStep + levelW * 0.10f - camX
            if (lx > -px * 40f && lx < w + px * 40f) {
                paint.color = 0xFF332B1A.toInt()
                c.drawRect(lx - px * 1.5f, h * 0.16f, lx + px * 1.5f, h * 0.20f, paint)
                val fl = 0.85f + 0.15f * sin(animT * 7f + li)
                paint.color = 0x33FFC107
                c.drawCircle(lx, h * 0.215f, px * 20f * fl, paint)
                paint.color = 0x88FFD54F.toInt()
                c.drawCircle(lx, h * 0.215f, px * 7f * fl, paint)
                paint.color = 0xEEFFF8E1.toInt()
                c.drawCircle(lx, h * 0.215f, px * 3f * fl, paint)
            }
            li++
        }

        // пыль в воздухе
        for (i in 0 until 18) {
            val seed = i * 53.3f
            val dx2 = (seed * 17f - camX * 0.15f) % w
            val dy2 = (seed * 29f + animT * 12f) % (h * 0.7f)
            paint.color = 0x22FFE0B2
            c.drawCircle(dx2, dy2, px * 0.8f, paint)
        }

        // затемнение по краям
        val sh = android.graphics.RadialGradient(
            w / 2f, h * 0.55f, w * 0.85f,
            intArrayOf(0x00000000, 0x33000000, 0x99000000.toInt()),
            floatArrayOf(0f, 0.6f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = sh
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }

    // ─────────────── фон болота ───────────────
    private fun drawSwamp(c: Canvas) {
        val g = android.graphics.LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0xFF5B6B4A.toInt(), 0xFF7E8C63.toInt(), 0xFF9AA87A.toInt()),
            floatArrayOf(0f, 0.5f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = g
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // дальние деревья в тумане
        paint.color = 0x44556B44
        var tx = -((camX * 0.18f) % (px * 55f))
        while (tx < w + px * 55f) {
            val th = h * (0.28f + 0.10f * sin(tx * 0.01f))
            c.drawRect(tx, h * 0.60f - th, tx + px * 9f, h * 0.68f, paint)
            c.drawCircle(tx + px * 4.5f, h * 0.60f - th, px * 16f, paint)
            tx += px * 55f
        }

        // камыш
        paint.color = 0x88336B33.toInt()
        var rxx = -((camX * 0.5f) % (px * 24f))
        while (rxx < w + px * 24f) {
            val rh2 = h * (0.10f + 0.05f * sin(rxx * 0.03f))
            c.drawRect(rxx, h * 0.78f - rh2, rxx + px * 1.6f, h * 0.79f, paint)
            rxx += px * 24f
        }

        // вода
        paint.color = 0xFF3E5A3A.toInt()
        c.drawRect(0f, h * 0.78f, w, h, paint)
        paint.color = 0xFF4E6B46.toInt()
        c.drawRect(0f, h * 0.78f, w, h * 0.81f, paint)

        // круги на воде
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = px * 0.9f
        for (i in 0 until 5) {
            val cxp = ((i * 220f - camX * 0.6f) % (w + px * 100f)) - px * 50f
            val rp = ((animT * 14f + i * 30f) % 60f) + px * 3f
            paint.color = 0x448FBF7F
            c.drawCircle(cxp, h * 0.86f, rp, paint)
        }
        paint.style = Paint.Style.FILL

        // туман полосами
        for (i in 0 until 4) {
            val fy = h * (0.60f + i * 0.07f)
            paint.color = 0x22E8F0DC
            c.drawRect(0f, fy, w, fy + h * 0.055f, paint)
        }

        // светлячки
        for (i in 0 until 14) {
            val seed = i * 41.7f
            val fx = (seed * 19f - camX * 0.4f) % w
            val fy = h * (0.35f + 0.35f * ((sin(animT * 0.7f + seed) + 1f) / 2f))
            paint.color = if (i % 3 == 0) 0x99FFEB3B.toInt() else 0x66B2FF59
            c.drawCircle(fx, fy, px * 1.2f, paint)
        }
    }

    // ─────────────── фон реки ───────────────
    private fun drawRiver(c: Canvas) {
        val g = android.graphics.LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0xFF4A90D9.toInt(), 0xFF87CEEB.toInt(), 0xFFB8E0F0.toInt()),
            floatArrayOf(0f, 0.5f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = g
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // облака
        for (i in 0 until 4) {
            val cx4 = ((i * 260f - camX * 0.12f) % (w + px * 200f)) - px * 100f
            val cy4 = h * (0.12f + (i % 2) * 0.06f)
            paint.color = 0xCCFFFFFF.toInt()
            c.drawCircle(cx4, cy4, px * 18f, paint)
            c.drawCircle(cx4 + px * 16f, cy4 - px * 5f, px * 13f, paint)
            c.drawCircle(cx4 - px * 15f, cy4 + px * 3f, px * 11f, paint)
        }

        // дальний берег с лесом
        paint.color = 0x66558B2F
        var tx5 = -((camX * 0.22f) % (px * 48f))
        while (tx5 < w + px * 48f) {
            val th5 = h * (0.10f + 0.04f * sin(tx5 * 0.02f))
            c.drawRect(tx5, h * 0.58f - th5, tx5 + px * 6f, h * 0.62f, paint)
            c.drawCircle(tx5 + px * 16f, h * 0.58f - th5 * 0.7f, px * 13f, paint)
            tx5 += px * 48f
        }

        // линия берега
        paint.color = 0xFF9E8B5A.toInt()
        c.drawRect(0f, h * 0.615f, w, h * 0.66f, paint)
        paint.color = 0xFF7E6E45.toInt()
        c.drawRect(0f, h * 0.615f, w, h * 0.625f, paint)

        // вода
        val wg = android.graphics.LinearGradient(
            0f, h * 0.66f, 0f, h,
            intArrayOf(0xFF2E7DA8.toInt(), 0xFF1B5A7A.toInt()),
            null, android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = wg
        c.drawRect(0f, h * 0.66f, w, h, paint)
        paint.shader = null

        // блики-волны
        paint.color = 0x55A8D8EA
        var wv = 0
        while (wv < 7) {
            val wy = h * (0.68f + wv * 0.045f)
            val off = sin(animT * 1.4f + wv) * px * 6f
            var wx = -((camX * 0.7f + off) % (px * 70f))
            while (wx < w + px * 70f) {
                c.drawRect(wx, wy, wx + px * 28f, wy + px * 1.1f, paint)
                wx += px * 70f
            }
            wv++
        }

        // кувшинки
        for (i in 0 until 5) {
            val lxp = ((i * 190f - camX * 0.5f) % (w + px * 120f)) - px * 60f
            val lyp = h * (0.80f + (i % 2) * 0.06f) + sin(animT + i) * px * 1.2f
            paint.color = 0xFF2E7D32.toInt()
            c.drawCircle(lxp, lyp, px * 3.4f, paint)
            paint.color = 0xFF43A047.toInt()
            c.drawCircle(lxp, lyp, px * 3f, paint)
        }
    }

    // ─────────────── фон тёмного леса ───────────────
    private fun drawForest(c: Canvas) {
        val g = android.graphics.LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0xFF0D1A10.toInt(), 0xFF1B2E1F.toInt(), 0xFF2E4028.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = g
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // луна
        paint.color = 0x22E8F5E9
        c.drawCircle(w * 0.78f, h * 0.14f, px * 30f, paint)
        paint.color = 0xEEF1F8E9.toInt()
        c.drawCircle(w * 0.78f, h * 0.14f, px * 13f, paint)
        paint.color = 0xFF1B2E1F.toInt()
        c.drawCircle(w * 0.78f + px * 6f, h * 0.14f - px * 3f, px * 11f, paint)

        // дальние стволы
        paint.color = 0x33423A2E
        var tx7 = -((camX * 0.18f) % (px * 40f))
        while (tx7 < w + px * 40f) {
            c.drawRect(tx7, 0f, tx7 + px * 5f, h * 0.85f, paint)
            tx7 += px * 40f
        }

        // ближние стволы с корой
        var tx8 = -((camX * 0.45f) % (px * 120f))
        while (tx8 < w + px * 120f) {
            val trunkW = px * (9f + (tx8.toInt() % 4) * 2f)
            paint.color = 0xFF2B2118.toInt()
            c.drawRect(tx8, 0f, tx8 + trunkW, h * 0.90f, paint)
            paint.color = 0xFF3E3025.toInt()
            c.drawRect(tx8 + px * 2f, 0f, tx8 + trunkW - px * 2f, h * 0.90f, paint)
            // трещины коры
            paint.color = 0xFF21180F.toInt()
            var ty8 = h * 0.10f
            while (ty8 < h * 0.80f) {
                c.drawRect(tx8 + px * 4f, ty8, tx8 + px * 5f, ty8 + px * 8f, paint)
                ty8 += px * 22f
            }
            // ветка
            paint.color = 0xFF2B2118.toInt()
            c.drawRect(tx8 + trunkW, h * 0.18f, tx8 + trunkW + px * 18f, h * 0.20f, paint)
            tx8 += px * 120f
        }

        // листва-кроны сверху
        paint.color = 0xCC16281A.toInt()
        var lx9 = -((camX * 0.30f) % (px * 70f))
        while (lx9 < w + px * 70f) {
            c.drawCircle(lx9 + px * 20f, -px * 4f, px * 34f, paint)
            c.drawCircle(lx9 + px * 55f, px * 4f, px * 26f, paint)
            lx9 += px * 70f
        }

        // туман у земли
        paint.color = 0x22C8D8C0
        c.drawRect(0f, h * 0.62f, w, h * 0.78f, paint)

        // светлячки
        for (i in 0 until 16) {
            val seed = i * 47.3f
            val fx = (seed * 21f - camX * 0.35f) % w
            val fy = h * (0.30f + 0.40f * ((sin(animT * 0.6f + seed) + 1f) / 2f))
            paint.color = if (i % 4 == 0) 0xAAFFEB3B.toInt() else 0x66A5D6A7
            c.drawCircle(fx, fy, px * 1.1f, paint)
        }
    }

    // ─────────────── фон пляжа ───────────────
    private fun drawBeach(c: Canvas) {
        // небо
        val g = android.graphics.LinearGradient(
            0f, 0f, 0f, h * 0.62f,
            intArrayOf(0xFF4FC3F7.toInt(), 0xFFB3E5FC.toInt(), 0xFFFFF9C4.toInt()),
            null, android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = g
        c.drawRect(0f, 0f, w, h * 0.62f, paint)
        paint.shader = null

        // солнце
        paint.color = 0x44FFD54F
        c.drawCircle(w * 0.80f, h * 0.14f, px * 34f, paint)
        paint.color = 0xFFFFEE58.toInt()
        c.drawCircle(w * 0.80f, h * 0.14f, px * 15f, paint)

        // облака
        for (i in 0 until 5) {
            val cx8 = ((i * 230f - camX * 0.10f) % (w + px * 180f)) - px * 90f
            val cy8 = h * (0.09f + (i % 3) * 0.05f)
            paint.color = 0xEEFFFFFF.toInt()
            c.drawCircle(cx8, cy8, px * 14f, paint)
            c.drawCircle(cx8 + px * 14f, cy8 - px * 4f, px * 11f, paint)
            c.drawCircle(cx8 - px * 13f, cy8 + px * 2f, px * 9f, paint)
        }

        // море до горизонта
        val wg = android.graphics.LinearGradient(
            0f, h * 0.56f, 0f, h * 0.74f,
            intArrayOf(0xFF0288D1.toInt(), 0xFF4FC3F7.toInt()),
            null, android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = wg
        c.drawRect(0f, h * 0.56f, w, h * 0.74f, paint)
        paint.shader = null
        // горизонт
        paint.color = 0xFF0277BD.toInt()
        c.drawRect(0f, h * 0.558f, w, h * 0.565f, paint)

        // волны на море
        paint.color = 0x88E1F5FE.toInt()
        var wv2 = 0
        while (wv2 < 4) {
            val wy2 = h * (0.60f + wv2 * 0.035f)
            val off2 = sin(animT * 1.6f + wv2) * px * 8f
            var wx2 = -((camX * 0.8f + off2) % (px * 60f))
            while (wx2 < w + px * 60f) {
                c.drawRect(wx2, wy2, wx2 + px * 22f, wy2 + px * 1.2f, paint)
                wx2 += px * 60f
            }
            wv2++
        }

        // прибой у берега
        paint.color = 0xFFE1F5FE.toInt()
        val surf = sin(animT * 2.2f) * px * 3f
        c.drawRect(0f, h * 0.735f + surf, w, h * 0.755f + surf, paint)
        paint.color = 0xAAFFFFFF.toInt()
        c.drawRect(0f, h * 0.745f + surf, w, h * 0.752f + surf, paint)

        // песок
        val sg = android.graphics.LinearGradient(
            0f, h * 0.75f, 0f, h,
            intArrayOf(0xFFF0E0A8.toInt(), 0xFFDCC58A.toInt()),
            null, android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = sg
        c.drawRect(0f, h * 0.755f, w, h, paint)
        paint.shader = null

        // ракушки и камешки
        for (i in 0 until 12) {
            val sx8 = ((i * 137f - camX * 0.9f) % (w + px * 60f)) - px * 30f
            val sy8 = h * (0.80f + (i % 4) * 0.045f)
            if (i % 3 == 0) {
                paint.color = 0xFFFFF3E0.toInt()
                c.drawCircle(sx8, sy8, px * 1.6f, paint)
            } else {
                paint.color = 0x55A1887F
                c.drawCircle(sx8, sy8, px * 1.2f, paint)
            }
        }

        // пальмы на дальнем плане
        var pxp = -((camX * 0.25f) % (px * 150f))
        while (pxp < w + px * 150f) {
            paint.color = 0xFF4E342E.toInt()
            c.drawRect(pxp, h * 0.40f, pxp + px * 3f, h * 0.62f, paint)
            paint.color = 0xFF2E7D32.toInt()
            c.drawRect(pxp - px * 12f, h * 0.38f, pxp + px * 15f, h * 0.41f, paint)
            c.drawRect(pxp - px * 8f, h * 0.41f, pxp + px * 11f, h * 0.435f, paint)
            pxp += px * 150f
        }
    }

    // ─────────────── фон городской стройки ───────────────
    private fun drawSite(c: Canvas) {
        val g = android.graphics.LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0xFF78909C.toInt(), 0xFFB0BEC5.toInt(), 0xFFCFD8DC.toInt()),
            null, android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = g
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // корпуса домов на фоне
        var bx10 = -((camX * 0.15f) % (px * 130f))
        var bi = 0
        while (bx10 < w + px * 130f) {
            val bh10 = h * (0.30f + (bi % 3) * 0.10f)
            paint.color = 0x66B0BEC5
            c.drawRect(bx10, h * 0.66f - bh10, bx10 + px * 90f, h * 0.66f, paint)
            // окна
            paint.color = 0x4478909C
            var wy10 = h * 0.66f - bh10 + px * 8f
            while (wy10 < h * 0.64f) {
                c.drawRect(bx10 + px * 8f, wy10, bx10 + px * 22f, wy10 + px * 10f, paint)
                c.drawRect(bx10 + px * 32f, wy10, bx10 + px * 46f, wy10 + px * 10f, paint)
                wy10 += px * 18f
            }
            bx10 += px * 130f
            bi++
        }

        // краны
        var cx10 = -((camX * 0.35f) % (px * 320f))
        while (cx10 < w + px * 320f) {
            paint.color = 0xFFFFC107.toInt()
            c.drawRect(cx10, h * 0.10f, cx10 + px * 4f, h * 0.66f, paint)
            c.drawRect(cx10 - px * 50f, h * 0.10f, cx10 + px * 70f, h * 0.135f, paint)
            // решётка
            paint.color = 0x99FFC107.toInt()
            var ly10 = h * 0.14f
            while (ly10 < h * 0.64f) {
                c.drawRect(cx10, ly10, cx10 + px * 4f, ly10 + px * 1f, paint)
                ly10 += px * 10f
            }
            // трос с грузом
            paint.color = 0xFF424242.toInt()
            c.drawRect(cx10 + px * 50f, h * 0.135f, cx10 + px * 51f, h * 0.42f, paint)
            paint.color = 0xFF616161.toInt()
            c.drawRect(cx10 + px * 44f, h * 0.42f, cx10 + px * 57f, h * 0.50f, paint)
            cx10 += px * 320f
        }

        // леса из труб
        paint.color = 0x99FF7043.toInt()
        var sx10 = -((camX * 0.55f) % (px * 44f))
        while (sx10 < w + px * 44f) {
            c.drawRect(sx10, h * 0.30f, sx10 + px * 2.5f, h * 0.78f, paint)
            sx10 += px * 44f
        }
        paint.color = 0x77FF7043
        var hy10 = h * 0.30f
        while (hy10 < h * 0.78f) {
            c.drawRect(0f, hy10, w, hy10 + px * 2f, paint)
            hy10 += px * 22f
        }

        // земля
        paint.color = 0xFF6D4C41.toInt()
        c.drawRect(0f, h * 0.78f, w, h, paint)
        paint.color = 0xFF8D6E63.toInt()
        c.drawRect(0f, h * 0.78f, w, h * 0.80f, paint)

        // лужи и грязь
        for (i in 0 until 8) {
            val px11 = ((i * 170f - camX * 0.9f) % (w + px * 80f)) - px * 40f
            val py11 = h * (0.86f + (i % 3) * 0.035f)
            paint.color = 0x88374F5F.toInt()
            c.drawRect(px11, py11, px11 + px * (12f + i % 4 * 5f), py11 + px * 1.8f, paint)
        }

        // пыль
        for (i in 0 until 16) {
            val seed = i * 43.1f
            val dx11 = (seed * 23f - camX * 0.5f) % w
            val dy11 = (seed * 31f + animT * 8f) % (h * 0.7f)
            paint.color = 0x22FFF8E1
            c.drawCircle(dx11, dy11, px * 0.9f, paint)
        }
    }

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
            val r = px * 3.2f
            // тёмный ободок
            paint.color = 0xFF8A5A00.toInt()
            c.drawCircle(coin.x, coin.y, r + px * 0.7f, paint)
            // золото
            paint.color = cGold
            c.drawCircle(coin.x, coin.y, r, paint)
            // блик сверху-слева
            paint.color = 0xFFFFF8B0.toInt()
            c.drawCircle(coin.x - r * 0.28f, coin.y - r * 0.28f, r * 0.45f, paint)
            // светлое кольцо внутри
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = px * 0.7f
            paint.color = 0xFFC98A00.toInt()
            c.drawCircle(coin.x, coin.y, r * 0.62f, paint)
            paint.style = Paint.Style.FILL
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
                KIND_ANT -> {
                    val ax = e.x; val ay = e.y; val aw = e.ww; val ah = e.hh
                    val dark2 = 0xFF1B0F0F.toInt()
                    val body2 = if (e.hp <= 0) 0x66FFFFFF else 0xFF7A1F1F.toInt()
                    // тёмное тело с сегментами
                    paint.color = dark2
                    c.drawRect(ax, ay + ah * 0.35f, ax + aw, ay + ah * 0.85f, paint)
                    paint.color = body2
                    c.drawRect(ax + px * 0.5f, ay + ah * 0.40f, ax + aw - px * 0.5f, ay + ah * 0.80f, paint)
                    // голова
                    paint.color = dark2
                    c.drawCircle(ax + (if (e.dir > 0) aw - px * 1.2f else px * 1.2f), ay + ah * 0.55f, px * 3f, paint)
                    paint.color = body2
                    c.drawCircle(ax + (if (e.dir > 0) aw - px * 1.5f else px * 1.5f), ay + ah * 0.55f, px * 2.2f, paint)
                    // усики
                    paint.color = dark2
                    val hd = if (e.dir > 0) aw - px * 2f else px * 2f
                    c.drawRect(hd - px * 0.4f, ay + ah * 0.15f, hd + px * 0.4f, ay + ah * 0.42f, paint)
                    // лапки бегут
                    for (k in 0 until 3) {
                        val lx = ax + aw * (0.25f + k * 0.25f)
                        val wig = sin(animT * 14f + k * 1.5f) * px * 1.2f
                        c.drawRect(lx - px * 0.5f, ay + ah * 0.78f, lx + px * 0.5f, ay + ah * 0.95f + wig, paint)
                    }
                }

                KIND_BAT -> {
                    val bx = e.x; val by = e.y; val bw = e.ww; val bh = e.hh
                    val flap = sin(animT * 16f + e.phase * 3f)
                    paint.color = 0xFF2A2233.toInt()
                    // крылья
                    c.drawRect(bx - px * 3f, by + bh * 0.30f + flap * px * 2f, bx + bw * 0.42f, by + bh * 0.55f + flap * px * 2f, paint)
                    c.drawRect(bx + bw * 0.58f, by + bh * 0.30f - flap * px * 2f, bx + bw + px * 3f, by + bh * 0.55f - flap * px * 2f, paint)
                    // тело
                    paint.color = 0xFF19121F.toInt()
                    c.drawCircle(bx + bw / 2f, by + bh * 0.5f, px * 3.2f, paint)
                    // ушки
                    c.drawRect(bx + bw * 0.42f, by + bh * 0.18f, bx + bw * 0.48f, by + bh * 0.40f, paint)
                    c.drawRect(bx + bw * 0.55f, by + bh * 0.18f, bx + bw * 0.61f, by + bh * 0.40f, paint)
                    // глаза горят красным
                    paint.color = 0xFFFF3B3B.toInt()
                    c.drawCircle(bx + bw * 0.44f, by + bh * 0.47f, px * 0.9f, paint)
                    c.drawCircle(bx + bw * 0.58f, by + bh * 0.47f, px * 0.9f, paint)
                }

                KIND_FIREBUG -> {
                    val fx2 = e.x; val fy2 = e.y; val fw = e.ww; val fh = e.hh
                    val glow = 0.7f + 0.3f * sin(animT * 10f + e.phase)
                    // тёмный панцирь
                    paint.color = 0xFF2B0A0A.toInt()
                    c.drawCircle(fx2 + fw / 2f, fy2 + fh * 0.55f, fw * 0.42f, paint)
                    // раскалённые полосы
                    paint.color = 0xFFFF6D00.toInt()
                    c.drawCircle(fx2 + fw / 2f, fy2 + fh * 0.55f, fw * 0.30f * glow, paint)
                    paint.color = 0xFFFFC400.toInt()
                    c.drawCircle(fx2 + fw / 2f, fy2 + fh * 0.55f, fw * 0.16f * glow, paint)
                    // лапы
                    paint.color = 0xFF2B0A0A.toInt()
                    for (k in 0 until 4) {
                        val lx = fx2 + fw * (0.15f + k * 0.23f)
                        val wig = sin(animT * 12f + k) * px * 1.2f
                        c.drawRect(lx - px * 0.5f, fy2 + fh * 0.78f, lx + px * 0.5f, fy2 + fh * 0.98f + wig, paint)
                    }
                    // рожки с огоньками
                    c.drawRect(fx2 + fw * 0.25f, fy2 + fh * 0.10f, fx2 + fw * 0.31f, fy2 + fh * 0.38f, paint)
                    c.drawRect(fx2 + fw * 0.69f, fy2 + fh * 0.10f, fx2 + fw * 0.75f, fy2 + fh * 0.38f, paint)
                    paint.color = 0xFFFFB300.toInt()
                    c.drawCircle(fx2 + fw * 0.28f, fy2 + fh * 0.10f, px * 1.2f, paint)
                    c.drawCircle(fx2 + fw * 0.72f, fy2 + fh * 0.10f, px * 1.2f, paint)
                }

                KIND_LAVASLIME -> {
                    val sx3 = e.x; val sy3 = e.y; val sw = e.ww; val shh = e.hh
                    val pulse = 0.9f + 0.1f * sin(animT * 5f)
                    // тело из лавы
                    paint.color = 0xFF330A00.toInt()
                    c.drawRect(sx3, sy3 + shh * 0.25f, sx3 + sw, sy3 + shh, paint)
                    paint.color = 0xFFE64A19.toInt()
                    c.drawRect(sx3 + px * 0.6f, sy3 + shh * 0.32f, sx3 + sw - px * 0.6f, sy3 + shh - px * 0.6f, paint)
                    paint.color = 0xFFFFB300.toInt()
                    c.drawRect(sx3 + sw * 0.25f, sy3 + shh * 0.45f, sx3 + sw * 0.75f, sy3 + shh * 0.80f, paint)
                    // трещины светятся
                    paint.color = 0xFFFFF176.toInt()
                    c.drawCircle(sx3 + sw * 0.5f, sy3 + shh * 0.62f, px * 1.4f * pulse, paint)
                    // глаза
                    paint.color = 0xFF1A0000.toInt()
                    c.drawCircle(sx3 + sw * 0.36f, sy3 + shh * 0.50f, px * 1.3f, paint)
                    c.drawCircle(sx3 + sw * 0.64f, sy3 + shh * 0.50f, px * 1.3f, paint)
                }

                KIND_SPARK -> {
                    val kx = e.x + e.ww / 2f
                    val ky = e.y + e.hh / 2f
                    val glow = 0.8f + 0.2f * sin(animT * 14f)
                    // ореол
                    paint.color = 0x55FF6D00
                    c.drawCircle(kx, ky, px * 6f * glow, paint)
                    // ядро
                    paint.color = 0xFFFF9800.toInt()
                    c.drawCircle(kx, ky, px * 3.2f * glow, paint)
                    paint.color = 0xFFFFF59D.toInt()
                    c.drawCircle(kx, ky, px * 1.4f * glow, paint)
                    // хвостик искры
                    paint.color = 0x88FF6D00.toInt()
                    c.drawRect(kx - px * 1.2f, ky, kx + px * 1.2f, ky + px * 5f * glow, paint)
                }

                KIND_WHITERAT -> {
                    val rx = e.x; val ry = e.y; val rw = e.ww; val rh = e.hh
                    val bodyC = 0xFFF2F2F2.toInt()
                    val darkC = 0xFF2B2B2B.toInt()
                    val bob = if (e.y < e.baseY) px * 2f else 0f
                    // хвост
                    paint.color = 0xFFD7D7D7.toInt()
                    c.drawRect(rx - px * 3f, ry + rh * 0.62f, rx + px * 1f, ry + rh * 0.72f, paint)
                    // тело
                    paint.color = darkC
                    c.drawRect(rx - px * 0.5f, ry + rh * 0.35f - bob, rx + rw + px * 0.5f, ry + rh * 0.85f - bob, paint)
                    paint.color = bodyC
                    c.drawRect(rx, ry + rh * 0.38f - bob, rx + rw, ry + rh * 0.82f - bob, paint)
                    // голова
                    paint.color = darkC
                    c.drawCircle(rx + (if (e.dir > 0) rw - px * 1f else px * 1f), ry + rh * 0.45f - bob, px * 3.4f, paint)
                    paint.color = bodyC
                    c.drawCircle(rx + (if (e.dir > 0) rw - px * 1.3f else px * 1.3f), ry + rh * 0.45f - bob, px * 2.6f, paint)
                    // уши
                    c.drawCircle(rx + (if (e.dir > 0) rw - px * 1f else px * 1f), ry + rh * 0.28f - bob, px * 1.6f, paint)
                    // светящиеся глаза
                    val gx = if (e.dir > 0) rw - px * 2f else px * 2f
                    val gl = 0.7f + 0.3f * sin(animT * 7f + e.phase)
                    paint.color = 0x66C8FF00
                    c.drawCircle(rx + gx, ry + rh * 0.42f - bob, px * 2.2f * gl, paint)
                    paint.color = 0xFFD4FF3F.toInt()
                    c.drawCircle(rx + gx, ry + rh * 0.42f - bob, px * 1.1f * gl, paint)
                    // лапки
                    paint.color = 0xFFD7D7D7.toInt()
                    for (k in 0 until 2) {
                        val lx = rx + rw * (0.30f + k * 0.40f)
                        val wig2 = sin(animT * 18f + k * 2f) * px * 1.1f
                        c.drawRect(lx - px * 0.5f, ry + rh * 0.80f - bob, lx + px * 0.5f, ry + rh * 0.98f + wig2 - bob, paint)
                    }
                }

                KIND_GASBLOW -> {
                    val gx2 = e.x + e.ww / 2f
                    val gy2 = e.y + e.hh * 0.55f
                    // надувается перед выбросом
                    val ch = ((2.4f - e.cd) / 2.4f).coerceIn(0f, 1f)
                    val rr2 = px * (2.2f + ch * 2.6f)
                    paint.color = 0x33B2FF59
                    c.drawCircle(gx2, gy2, rr2 * 1.8f, paint)
                    paint.color = 0x88AEEA00.toInt()
                    c.drawCircle(gx2, gy2, rr2, paint)
                    paint.color = 0xFF7CB342.toInt()
                    c.drawCircle(gx2 - rr2 * 0.25f, gy2 - rr2 * 0.25f, rr2 * 0.35f, paint)
                    // ствол трубы
                    paint.color = 0xFF5D4037.toInt()
                    c.drawRect(gx2 - px * 1.2f, gy2 + rr2, gx2 + px * 1.2f, gy2 + rr2 + px * 3f, paint)
                }

                KIND_FROG -> {
                    val fx3 = e.x; val fy3 = e.y; val fw2 = e.ww; val fh2 = e.hh
                    val green = 0xFF4CAF50.toInt()
                    val dark = 0xFF1B5E20.toInt()
                    // лапки
                    paint.color = dark
                    c.drawRect(fx3 - px * 2f, fy3 + fh2 * 0.72f, fx3 + px * 2f, fy3 + fh2 * 0.88f, paint)
                    c.drawRect(fx3 + fw2 - px * 2f, fy3 + fh2 * 0.72f, fx3 + fw2 + px * 2f, fy3 + fh2 * 0.88f, paint)
                    // тело
                    paint.color = dark
                    c.drawCircle(fx3 + fw2 / 2f, fy3 + fh2 * 0.6f, fw2 * 0.52f, paint)
                    paint.color = green
                    c.drawCircle(fx3 + fw2 / 2f, fy3 + fh2 * 0.6f, fw2 * 0.44f, paint)
                    // брюхо
                    paint.color = 0xFFC5E1A5.toInt()
                    c.drawCircle(fx3 + fw2 / 2f, fy3 + fh2 * 0.70f, fw2 * 0.26f, paint)
                    // глаза
                    paint.color = dark
                    c.drawCircle(fx3 + fw2 * 0.32f, fy3 + fh2 * 0.30f, px * 2.6f, paint)
                    c.drawCircle(fx3 + fw2 * 0.68f, fy3 + fh2 * 0.30f, px * 2.6f, paint)
                    paint.color = Color.WHITE
                    c.drawCircle(fx3 + fw2 * 0.32f, fy3 + fh2 * 0.30f, px * 1.4f, paint)
                    c.drawCircle(fx3 + fw2 * 0.68f, fy3 + fh2 * 0.30f, px * 1.4f, paint)
                    paint.color = C_BLACK
                    c.drawCircle(fx3 + fw2 * 0.32f, fy3 + fh2 * 0.31f, px * 0.7f, paint)
                    c.drawCircle(fx3 + fw2 * 0.68f, fy3 + fh2 * 0.31f, px * 0.7f, paint)
                    // рот
                    paint.color = 0xFF8B0000.toInt()
                    c.drawRect(fx3 + fw2 * 0.28f, fy3 + fh2 * 0.52f, fx3 + fw2 * 0.72f, fy3 + fh2 * 0.60f, paint)
                }

                KIND_LEECH -> {
                    val lx3 = e.x; val ly3 = e.y; val lw = e.ww; val lh = e.hh
                    val wob = sin(animT * 4f + e.phase) * px * 1.5f
                    paint.color = 0xFF5D1A1A.toInt()
                    // тело тянется
                    var seg = 0
                    while (seg < 5) {
                        val sx4 = lx3 + lw * 0.5f + sin(animT * 3f + seg * 0.8f) * px * 2f
                        val sy4 = ly3 + lh * (0.85f - seg * 0.16f) + wob * (seg / 5f)
                        paint.color = if (seg % 2 == 0) 0xFF6D2B2B.toInt() else 0xFF8B3A3A.toInt()
                        c.drawCircle(sx4, sy4, px * (2.4f - seg * 0.28f), paint)
                        seg++
                    }
                    // пасть
                    paint.color = 0xFF2B0A0A.toInt()
                    c.drawCircle(lx3 + lw * 0.5f, ly3 + lh * 0.10f, px * 2.2f, paint)
                }

                KIND_MOSQUITO -> {
                    val mx2 = e.x + e.ww / 2f
                    val my2 = e.y + e.hh / 2f
                    val jit = sin(animT * 30f) * px * 0.6f
                    // полупрозрачные крылья
                    paint.color = 0x88E1F5FE.toInt()
                    val wing = sin(animT * 40f) * px * 2f
                    c.drawRect(mx2 - px * 6f, my2 - px * 2f + wing, mx2 - px * 1f, my2 + px * 1f, paint)
                    c.drawRect(mx2 + px * 1f, my2 - px * 2f - wing, mx2 + px * 6f, my2 + px * 1f, paint)
                    // тело
                    paint.color = 0xFF3E2723.toInt()
                    c.drawCircle(mx2, my2 + jit, px * 2.4f, paint)
                    // брюшко полосатое
                    paint.color = 0xFF6D4C41.toInt()
                    c.drawRect(mx2 - px * 1.2f, my2 + px * 2f + jit, mx2 + px * 1.2f, my2 + px * 5.5f + jit, paint)
                    // хоботок
                    paint.color = 0xFF212121.toInt()
                    c.drawRect(mx2 - px * 0.35f, my2 + px * 5.5f + jit, mx2 + px * 0.35f, my2 + px * 8f + jit, paint)
                    // лапки
                    for (k in 0 until 3) {
                        val lx4 = mx2 + (k - 1) * px * 1.8f
                        c.drawRect(lx4 - px * 0.25f, my2 - px * 0.5f + jit, lx4 + px * 0.25f, my2 + px * 3f + jit, paint)
                    }
                    // глаза красные
                    paint.color = 0xFFFF1744.toInt()
                    c.drawCircle(mx2 - px * 1.1f, my2 - px * 1.2f + jit, px * 0.9f, paint)
                    c.drawCircle(mx2 + px * 1.1f, my2 - px * 1.2f + jit, px * 0.9f, paint)
                }


                KIND_FISH -> {
                    val fx4 = e.x; val fy4 = e.y; val fw3 = e.ww; val fh3 = e.hh
                    val wig = sin(animT * 12f + e.phase) * px * 1.5f
                    paint.color = 0xFF607D8B.toInt()
                    c.drawRect(fx4, fy4 + fh3 * 0.38f + wig, fx4 + fw3 * 0.30f, fy4 + fh3 * 0.62f - wig, paint)
                    paint.color = 0xFF455A64.toInt()
                    c.drawRect(fx4 + fw3 * 0.25f, fy4 + fh3 * 0.30f, fx4 + fw3 * 0.85f, fy4 + fh3 * 0.70f, paint)
                    paint.color = 0xFF78909C.toInt()
                    c.drawRect(fx4 + fw3 * 0.30f, fy4 + fh3 * 0.35f, fx4 + fw3 * 0.80f, fy4 + fh3 * 0.65f, paint)
                    paint.color = 0xFF90A4AE.toInt()
                    c.drawRect(fx4 + fw3 * 0.45f, fy4 + fh3 * 0.18f, fx4 + fw3 * 0.62f, fy4 + fh3 * 0.34f, paint)
                    paint.color = Color.WHITE
                    c.drawCircle(fx4 + fw3 * 0.75f, fy4 + fh3 * 0.44f, px * 1.5f, paint)
                    paint.color = C_BLACK
                    c.drawCircle(fx4 + fw3 * 0.76f, fy4 + fh3 * 0.44f, px * 0.7f, paint)
                    if (e.y < e.baseY - px * 3f) {
                        paint.color = 0x88E1F5FE.toInt()
                        c.drawCircle(fx4 + fw3 * 0.5f, fy4 + fh3 * 1.05f, px * 1.6f, paint)
                        c.drawCircle(fx4 + fw3 * 0.3f, fy4 + fh3 * 1.15f, px * 1.1f, paint)
                    }
                }

                KIND_HEDGEHOG -> {
                    val ex3 = e.x; val ey3 = e.y; val ew3 = e.ww; val eh3 = e.hh
                    paint.color = 0xFF6D4C41.toInt()
                    for (k in 0 until 8) {
                        val ang = -animT * 10f + k * 0.785f
                        val rx5 = ex3 + ew3 / 2f + cos(ang) * ew3 * 0.58f
                        val ry5 = ey3 + eh3 / 2f + sin(ang) * eh3 * 0.58f
                        c.drawCircle(rx5, ry5, px * 1.4f, paint)
                    }
                    paint.color = 0xFF3E2723.toInt()
                    c.drawCircle(ex3 + ew3 / 2f, ey3 + eh3 / 2f, ew3 * 0.42f, paint)
                    paint.color = 0xFFD7CCC8.toInt()
                    c.drawCircle(ex3 + ew3 / 2f + (if (e.dir >= 0) ew3 * 0.24f else -ew3 * 0.24f), ey3 + eh3 * 0.58f, px * 2.6f, paint)
                    paint.color = C_BLACK
                    c.drawCircle(ex3 + ew3 / 2f + (if (e.dir >= 0) ew3 * 0.32f else -ew3 * 0.32f), ey3 + eh3 * 0.56f, px * 1.1f, paint)
                }

                KIND_PIKE_SMALL -> {
                    val px5 = e.x; val py5 = e.y; val pw5 = e.ww; val ph5 = e.hh
                    val wig = sin(animT * 14f + e.phase) * px * 2f
                    paint.color = 0xFF33691E.toInt()
                    c.drawRect(px5 - px * 2f, py5 + ph5 * 0.35f + wig, px5, py5 + ph5 * 0.66f - wig, paint)
                    c.drawRect(px5, py5 + ph5 * 0.40f, px5 + pw5, py5 + ph5 * 0.62f, paint)
                    paint.color = 0xFF558B2F.toInt()
                    c.drawRect(px5 + px, py5 + ph5 * 0.42f, px5 + pw5 - px, py5 + ph5 * 0.58f, paint)
                    paint.color = 0xFF9CCC65.toInt()
                    for (k in 0 until 3) {
                        c.drawRect(px5 + pw5 * (0.25f + k * 0.20f), py5 + ph5 * 0.45f, px5 + pw5 * (0.30f + k * 0.20f), py5 + ph5 * 0.52f, paint)
                    }
                    paint.color = 0xFF2E4A0E.toInt()
                    c.drawRect(px5 + pw5 - px * 3f, py5 + ph5 * 0.36f, px5 + pw5, py5 + ph5 * 0.64f, paint)
                    paint.color = Color.WHITE
                    c.drawRect(px5 + pw5 - px * 2.2f, py5 + ph5 * 0.46f, px5 + pw5 - px * 0.4f, py5 + ph5 * 0.51f, paint)
                    paint.color = 0xFFFFEB3B.toInt()
                    c.drawCircle(px5 + pw5 - px * 2.6f, py5 + ph5 * 0.40f, px * 1.2f, paint)
                }

                KIND_WOLF_SMALL -> {
                    val wx = e.x; val wy = e.y; val ww2 = e.ww; val wh2 = e.hh
                    val grey = 0xFF5D5D5D.toInt()
                    val greyD = 0xFF2E2E2E.toInt()
                    // хвост
                    paint.color = greyD
                    c.drawRect(wx - px * 3f, wy + wh2 * 0.35f, wx + px * 1f, wy + wh2 * 0.50f, paint)
                    // тело
                    paint.color = greyD
                    c.drawRect(wx, wy + wh2 * 0.38f, wx + ww2, wy + wh2 * 0.78f, paint)
                    paint.color = grey
                    c.drawRect(wx + px, wy + wh2 * 0.42f, wx + ww2 - px, wy + wh2 * 0.74f, paint)
                    // голова
                    paint.color = greyD
                    c.drawCircle(wx + ww2 * 0.86f, wy + wh2 * 0.40f, px * 3.4f, paint)
                    paint.color = grey
                    c.drawCircle(wx + ww2 * 0.86f, wy + wh2 * 0.40f, px * 2.8f, paint)
                    // морда
                    c.drawRect(wx + ww2 * 0.92f, wy + wh2 * 0.42f, wx + ww2 + px * 3f, wy + wh2 * 0.52f, paint)
                    // уши
                    c.drawRect(wx + ww2 * 0.80f, wy + wh2 * 0.20f, wx + ww2 * 0.86f, wy + wh2 * 0.36f, paint)
                    c.drawRect(wx + ww2 * 0.92f, wy + wh2 * 0.20f, wx + ww2 * 0.98f, wy + wh2 * 0.36f, paint)
                    // глаз
                    paint.color = 0xFFFFD54F.toInt()
                    c.drawCircle(wx + ww2 * 0.90f, wy + wh2 * 0.36f, px * 1.1f, paint)
                    // лапы
                    paint.color = greyD
                    for (k in 0 until 2) {
                        val lx8 = wx + ww2 * (0.25f + k * 0.45f)
                        val wig8 = sin(animT * 14f + k * 2f) * px * 1.2f
                        c.drawRect(lx8 - px * 0.6f, wy + wh2 * 0.74f, lx8 + px * 0.6f, wy + wh2 * 0.98f + wig8, paint)
                    }
                }

                KIND_BOAR -> {
                    val bx8 = e.x; val by8 = e.y; val bw8 = e.ww; val bh8 = e.hh
                    val brown = 0xFF4E342E.toInt()
                    val brownD = 0xFF2B1B14.toInt()
                    // тело
                    paint.color = brownD
                    c.drawRect(bx8, by8 + bh8 * 0.30f, bx8 + bw8, by8 + bh8 * 0.80f, paint)
                    paint.color = brown
                    c.drawRect(bx8 + px, by8 + bh8 * 0.34f, bx8 + bw8 - px, by8 + bh8 * 0.76f, paint)
                    // щетина
                    paint.color = brownD
                    for (k in 0 until 4) {
                        c.drawRect(bx8 + bw8 * (0.20f + k * 0.16f), by8 + bh8 * 0.20f, bx8 + bw8 * (0.24f + k * 0.16f), by8 + bh8 * 0.34f, paint)
                    }
                    // голова
                    paint.color = brownD
                    c.drawCircle(bx8 + bw8 * 0.85f, by8 + bh8 * 0.48f, px * 4f, paint)
                    paint.color = brown
                    c.drawCircle(bx8 + bw8 * 0.85f, by8 + bh8 * 0.48f, px * 3.2f, paint)
                    // пятачок
                    paint.color = 0xFFEF9A9A.toInt()
                    c.drawRect(bx8 + bw8 * 0.92f, by8 + bh8 * 0.50f, bx8 + bw8 + px * 2.5f, by8 + bh8 * 0.58f, paint)
                    // клык
                    paint.color = Color.WHITE
                    c.drawRect(bx8 + bw8 * 0.90f, by8 + bh8 * 0.56f, bx8 + bw8 * 0.94f, by8 + bh8 * 0.66f, paint)
                    // глаз
                    paint.color = 0xFFFF5252.toInt()
                    c.drawCircle(bx8 + bw8 * 0.86f, by8 + bh8 * 0.42f, px * 1f, paint)
                    // ноги
                    paint.color = brownD
                    for (k in 0 until 2) {
                        val lx9 = bx8 + bw8 * (0.20f + k * 0.50f)
                        val wig9 = sin(animT * 16f + k * 2f) * px * 1.5f
                        c.drawRect(lx9 - px * 0.8f, by8 + bh8 * 0.76f, lx9 + px * 0.8f, by8 + bh8 * 0.99f + wig9, paint)
                    }
                }

                KIND_OWL -> {
                    val ox = e.x + e.ww / 2f
                    val oy = e.y + e.hh / 2f
                    val flap = sin(animT * 8f + e.phase * 2f)
                    // крылья
                    paint.color = 0xFF5D4037.toInt()
                    c.drawRect(ox - px * 9f, oy - px * 2f + flap * px * 3f, ox - px * 2f, oy + px * 3f + flap * px * 3f, paint)
                    c.drawRect(ox + px * 2f, oy - px * 2f - flap * px * 3f, ox + px * 9f, oy + px * 3f - flap * px * 3f, paint)
                    // тело
                    paint.color = 0xFF3E2723.toInt()
                    c.drawCircle(ox, oy, px * 5f, paint)
                    paint.color = 0xFF6D4C41.toInt()
                    c.drawCircle(ox, oy, px * 4.2f, paint)
                    // брюшко светлое
                    paint.color = 0xFFD7CCC8.toInt()
                    c.drawCircle(ox, oy + px * 1.5f, px * 2.6f, paint)
                    // ушки-пучки
                    paint.color = 0xFF3E2723.toInt()
                    c.drawRect(ox - px * 4f, oy - px * 7f, ox - px * 2f, oy - px * 4f, paint)
                    c.drawRect(ox + px * 2f, oy - px * 7f, ox + px * 4f, oy - px * 4f, paint)
                    // глаза — большие жёлтые
                    paint.color = 0xFFFFC107.toInt()
                    c.drawCircle(ox - px * 1.9f, oy - px * 1.2f, px * 1.9f, paint)
                    c.drawCircle(ox + px * 1.9f, oy - px * 1.2f, px * 1.9f, paint)
                    paint.color = C_BLACK
                    c.drawCircle(ox - px * 1.9f, oy - px * 1.2f, px * 0.9f, paint)
                    c.drawCircle(ox + px * 1.9f, oy - px * 1.2f, px * 0.9f, paint)
                }

                KIND_JELLY -> {
                    val jx = e.x + e.ww / 2f
                    val jy = e.y + e.hh / 2f
                    val pulse = 1f + sin(animT * 3f + e.phase) * 0.15f
                    // купол
                    paint.color = 0x88F8BBD0.toInt()
                    c.drawCircle(jx, jy, px * 6f * pulse, paint)
                    paint.color = 0xCCE1BEE7.toInt()
                    c.drawCircle(jx, jy, px * 4.5f * pulse, paint)
                    // щупальца
                    paint.color = 0x99F8BBD0.toInt()
                    for (k in -2..2) {
                        val wob2 = sin(animT * 3f + k + e.phase) * px * 1.6f
                        var ty9 = jy + px * 4f
                        while (ty9 < jy + px * 13f) {
                            c.drawRect(jx + k * px * 2f + wob2, ty9, jx + k * px * 2f + wob2 + px * 0.9f, ty9 + px * 2.4f, paint)
                            ty9 += px * 2.6f
                        }
                    }
                    // блик
                    paint.color = 0xCCFFFFFF.toInt()
                    c.drawCircle(jx - px * 1.6f, jy - px * 1.6f, px * 1.1f, paint)
                }

                KIND_URCHIN -> {
                    val ux = e.x + e.ww / 2f
                    val uy = e.y + e.hh * 0.6f
                    val spin2 = animT * 2.5f
                    // иглы
                    paint.color = 0xFF212121.toInt()
                    for (k in 0 until 12) {
                        val ang2 = spin2 + k * 0.523f
                        val ex9 = ux + cos(ang2) * px * 6f
                        val ey9 = uy + sin(ang2) * px * 6f
                        c.drawRect(min(ux, ex9) - px * 0.5f, min(uy, ey9) - px * 0.5f,
                            max(ux, ex9) + px * 0.5f, max(uy, ey9) + px * 0.5f, paint)
                    }
                    // тело
                    paint.color = 0xFF37474F.toInt()
                    c.drawCircle(ux, uy, px * 3.4f, paint)
                    paint.color = 0xFF546E7A.toInt()
                    c.drawCircle(ux, uy, px * 2.6f, paint)
                }

                KIND_GULL -> {
                    val gx9 = e.x + e.ww / 2f
                    val gy9 = e.y + e.hh / 2f
                    val flap2 = sin(animT * 11f + e.phase * 2f)
                    // крылья
                    paint.color = 0xFFECEFF1.toInt()
                    c.drawRect(gx9 - px * 9f, gy9 - px * 2f + flap2 * px * 3f, gx9 - px * 1f, gy9 + px * 1.5f + flap2 * px * 3f, paint)
                    c.drawRect(gx9 + px * 1f, gy9 - px * 2f - flap2 * px * 3f, gx9 + px * 9f, gy9 + px * 1.5f - flap2 * px * 3f, paint)
                    // тёмные кончики
                    paint.color = 0xFF90A4AE.toInt()
                    c.drawRect(gx9 - px * 9f, gy9 - px * 2f + flap2 * px * 3f, gx9 - px * 6f, gy9 + px * 0.5f + flap2 * px * 3f, paint)
                    c.drawRect(gx9 + px * 6f, gy9 - px * 2f - flap2 * px * 3f, gx9 + px * 9f, gy9 + px * 0.5f - flap2 * px * 3f, paint)
                    // тело
                    paint.color = 0xFFF5F5F5.toInt()
                    c.drawRect(gx9 - px * 2.5f, gy9 - px * 2f, gx9 + px * 2.5f, gy9 + px * 2.5f, paint)
                    // голова и клюв
                    paint.color = 0xFFF5F5F5.toInt()
                    c.drawCircle(gx9 + (if (e.dir > 0) px * 2.6f else -px * 2.6f), gy9 - px * 1.5f, px * 2f, paint)
                    paint.color = 0xFFFFB300.toInt()
                    c.drawRect(gx9 + (if (e.dir > 0) px * 3.6f else -px * 6.4f), gy9 - px * 2f,
                        gx9 + (if (e.dir > 0) px * 6.4f else -px * 3.6f), gy9 - px * 1.2f, paint)
                    // глаз
                    paint.color = C_BLACK
                    c.drawCircle(gx9 + (if (e.dir > 0) px * 2.8f else -px * 2.8f), gy9 - px * 2f, px * 0.7f, paint)
                }

                KIND_WELDER -> {
                    val wx9 = e.x; val wy9 = e.y; val ww9 = e.ww; val wh9 = e.hh
                    val spark = 0.7f + 0.3f * sin(animT * 18f + e.phase)
                    // гусеничная база
                    paint.color = 0xFF263238.toInt()
                    c.drawRect(wx9, wy9 + wh9 * 0.72f, wx9 + ww9, wy9 + wh9 * 0.95f, paint)
                    paint.color = 0xFF455A64.toInt()
                    c.drawRect(wx9 + px, wy9 + wh9 * 0.78f, wx9 + ww9 - px, wy9 + wh9 * 0.89f, paint)
                    // корпус
                    paint.color = 0xFF37474F.toInt()
                    c.drawRect(wx9 + ww9 * 0.12f, wy9 + wh9 * 0.38f, wx9 + ww9 * 0.88f, wy9 + wh9 * 0.75f, paint)
                    paint.color = 0xFFFFB300.toInt()
                    c.drawRect(wx9 + ww9 * 0.12f, wy9 + wh9 * 0.52f, wx9 + ww9 * 0.88f, wy9 + wh9 * 0.57f, paint)
                    // манипулятор
                    paint.color = 0xFF546E7A.toInt()
                    c.drawRect(wx9 + ww9 * 0.60f, wy9 + wh9 * 0.16f, wx9 + ww9 * 0.68f, wy9 + wh9 * 0.40f, paint)
                    // сварочный огонь
                    paint.color = 0x66B3E5FC
                    c.drawCircle(wx9 + ww9 * 0.64f, wy9 + wh9 * 0.14f, px * 5f * spark, paint)
                    paint.color = 0xFFE1F5FE.toInt()
                    c.drawCircle(wx9 + ww9 * 0.64f, wy9 + wh9 * 0.14f, px * 2f * spark, paint)
                    // глаз-фонарь
                    paint.color = 0xFFFF5252.toInt()
                    c.drawCircle(wx9 + ww9 * 0.25f, wy9 + wh9 * 0.45f, px * 1.4f, paint)
                }

                KIND_DRONE -> {
                    val dx9 = e.x + e.ww / 2f
                    val dy9 = e.y + e.hh / 2f
                    val rot = sin(animT * 20f + e.phase) * px * 2f
                    // винты
                    paint.color = 0x66B0BEC5
                    c.drawRect(dx9 - px * 9f, dy9 - px * 4f + rot, dx9 - px * 2f, dy9 - px * 2.5f + rot, paint)
                    c.drawRect(dx9 + px * 2f, dy9 - px * 4f - rot, dx9 + px * 9f, dy9 - px * 2.5f - rot, paint)
                    // корпус
                    paint.color = 0xFF37474F.toInt()
                    c.drawRect(dx9 - px * 5f, dy9 - px * 2.5f, dx9 + px * 5f, dy9 + px * 2.5f, paint)
                    paint.color = 0xFFFFC107.toInt()
                    c.drawRect(dx9 - px * 3f, dy9 - px * 0.6f, dx9 + px * 3f, dy9 + px * 0.6f, paint)
                    // лампы
                    paint.color = 0xFF64FFDA.toInt()
                    c.drawCircle(dx9 - px * 3.6f, dy9 + px * 1.8f, px * 0.9f, paint)
                    c.drawCircle(dx9 + px * 3.6f, dy9 + px * 1.8f, px * 0.9f, paint)
                    // подвешенный груз
                    paint.color = 0xFF263238.toInt()
                    c.drawRect(dx9 - px * 0.4f, dy9 + px * 2.5f, dx9 + px * 0.4f, dy9 + px * 4f, paint)
                }

                KIND_BARREL -> {
                    val bx9 = e.x; val by9 = e.y; val bw9 = e.ww; val bh9 = e.hh
                    val spinB = animT * 8f * (if (e.dir > 0) 1f else -1f)
                    paint.color = 0xFF1E2A32.toInt()
                    c.drawCircle(bx9 + bw9 / 2f, by9 + bh9 / 2f, bw9 * 0.46f, paint)
                    paint.color = 0xFFB71C1C.toInt()
                    c.drawCircle(bx9 + bw9 / 2f, by9 + bh9 / 2f, bw9 * 0.40f, paint)
                    // полосы вращаются
                    paint.color = 0xFFEF5350.toInt()
                    for (k in 0 until 2) {
                        val dyB = sin(spinB + k * 1.57f) * bh9 * 0.28f
                        c.drawRect(bx9 + px, by9 + bh9 / 2f + dyB - px * 1.2f, bx9 + bw9 - px, by9 + bh9 / 2f + dyB + px * 1.2f, paint)
                    }
                    // блик
                    paint.color = 0x55FFFFFF
                    c.drawCircle(bx9 + bw9 * 0.33f, by9 + bh9 * 0.33f, px * 1.6f, paint)
                }

                KIND_SEAL -> {
                    val sx11 = e.x; val sy11 = e.y; val sw11 = e.ww; val sh11 = e.hh
                    val grey = 0xFF90A4AE.toInt()
                    val greyD = 0xFF546E7A.toInt()
                    // хвост-ласты
                    paint.color = greyD
                    c.drawRect(sx11 - px * 3f, sy11 + sh11 * 0.62f, sx11 + px * 2f, sy11 + sh11 * 0.80f, paint)
                    // тело
                    paint.color = greyD
                    c.drawCircle(sx11 + sw11 * 0.5f, sy11 + sh11 * 0.62f, sw11 * 0.48f, paint)
                    paint.color = grey
                    c.drawCircle(sx11 + sw11 * 0.5f, sy11 + sh11 * 0.60f, sw11 * 0.43f, paint)
                    // брюшко
                    paint.color = 0xFFCFD8DC.toInt()
                    c.drawCircle(sx11 + sw11 * 0.5f, sy11 + sh11 * 0.72f, sw11 * 0.26f, paint)
                    // голова
                    paint.color = grey
                    c.drawCircle(sx11 + (if (e.dir > 0) sw11 * 0.88f else sw11 * 0.12f), sy11 + sh11 * 0.42f, px * 3.6f, paint)
                    // глаза
                    paint.color = C_BLACK
                    c.drawCircle(sx11 + (if (e.dir > 0) sw11 * 0.90f else sw11 * 0.10f), sy11 + sh11 * 0.38f, px * 1.1f, paint)
                    paint.color = Color.WHITE
                    c.drawCircle(sx11 + (if (e.dir > 0) sw11 * 0.92f else sw11 * 0.08f), sy11 + sh11 * 0.35f, px * 0.5f, paint)
                    // усы
                    paint.color = 0xFFE0E0E0.toInt()
                    for (k in 0 until 3) {
                        val ax2 = sx11 + (if (e.dir > 0) sw11 * 0.94f else sw11 * 0.06f)
                        c.drawRect(ax2 - px * 0.2f, sy11 + sh11 * (0.44f + k * 0.03f), ax2 + px * (if (e.dir > 0) 3f else -3f), sy11 + sh11 * (0.46f + k * 0.03f), paint)
                    }
                }

                KIND_ICEBUG -> {
                    val ix = e.x + e.ww / 2f
                    val iy = e.y + e.hh * 0.58f
                    val ice = 0xFF81D4FA.toInt()
                    val iceD = 0xFF0277BD.toInt()
                    // лапы
                    paint.color = iceD
                    for (k in 0 until 4) {
                        val lx11 = ix + (k - 1.5f) * px * 2.6f
                        val wig11 = sin(animT * 12f + k) * px * 1.2f
                        c.drawRect(lx11 - px * 0.5f, iy, lx11 + px * 0.5f, iy + px * 5f + wig11, paint)
                    }
                    // панцирь
                    paint.color = iceD
                    c.drawCircle(ix, iy, px * 5.4f, paint)
                    paint.color = ice
                    c.drawCircle(ix, iy, px * 4.4f, paint)
                    // ледяные грани
                    paint.color = 0xCCFFFFFF.toInt()
                    c.drawRect(ix - px * 3f, iy - px * 4f, ix - px * 0.5f, iy - px * 1.5f, paint)
                    c.drawRect(ix + px * 1f, iy - px * 0.5f, ix + px * 3f, iy + px * 2f, paint)
                    // рог
                    paint.color = 0xFFE1F5FE.toInt()
                    c.drawRect(ix - px * 1f, iy - px * 9f, ix + px * 1f, iy - px * 5f, paint)
                    // глаза
                    paint.color = C_BLACK
                    c.drawCircle(ix - px * 2f, iy - px * 1.5f, px * 0.9f, paint)
                    c.drawCircle(ix + px * 2f, iy - px * 1.5f, px * 0.9f, paint)
                }

                KIND_SNOWOWL -> {
                    val ox2 = e.x + e.ww / 2f
                    val oy2 = e.y + e.hh / 2f
                    val flap3 = sin(animT * 9f + e.phase * 2f)
                    // крылья белые
                    paint.color = 0xFFFAFAFA.toInt()
                    c.drawRect(ox2 - px * 10f, oy2 - px * 2f + flap3 * px * 3f, ox2 - px * 2f, oy2 + px * 2f + flap3 * px * 3f, paint)
                    c.drawRect(ox2 + px * 2f, oy2 - px * 2f - flap3 * px * 3f, ox2 + px * 10f, oy2 + px * 2f - flap3 * px * 3f, paint)
                    // кончики
                    paint.color = 0xFFCFD8DC.toInt()
                    c.drawRect(ox2 - px * 10f, oy2 - px * 2f + flap3 * px * 3f, ox2 - px * 7f, oy2 + px * 0.5f + flap3 * px * 3f, paint)
                    c.drawRect(ox2 + px * 7f, oy2 - px * 2f - flap3 * px * 3f, ox2 + px * 10f, oy2 + px * 0.5f - flap3 * px * 3f, paint)
                    // тело
                    paint.color = 0xFFF5F5F5.toInt()
                    c.drawCircle(ox2, oy2, px * 5f, paint)
                    // пятна
                    paint.color = 0xFFE0E0E0.toInt()
                    c.drawCircle(ox2 - px * 2f, oy2 + px * 1.5f, px * 1.6f, paint)
                    c.drawCircle(ox2 + px * 2.2f, oy2 + px * 2f, px * 1.2f, paint)
                    // глаза — жёлтые
                    paint.color = 0xFFFFC107.toInt()
                    c.drawCircle(ox2 - px * 2f, oy2 - px * 1.4f, px * 1.9f, paint)
                    c.drawCircle(ox2 + px * 2f, oy2 - px * 1.4f, px * 1.9f, paint)
                    paint.color = C_BLACK
                    c.drawCircle(ox2 - px * 2f, oy2 - px * 1.4f, px * 0.9f, paint)
                    c.drawCircle(ox2 + px * 2f, oy2 - px * 1.4f, px * 0.9f, paint)
                    // клюв
                    paint.color = 0xFF9E9E9E.toInt()
                    c.drawRect(ox2 - px * 0.8f, oy2 + px * 0.4f, ox2 + px * 0.8f, oy2 + px * 2f, paint)
                }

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

    // ─────────────── босс ЭКСКАВАТОР (66 уровень, стройка) ───────────────
    private fun drawExcavatorBoss(c: Canvas, b: Boss) {
        val flash = b.hurtFlash > 0f && ((b.hurtFlash * 20).toInt() % 2 == 0)
        val yellow = if (flash) Color.WHITE else 0xFFFFC107.toInt()
        val yellowD = 0xFFB8860B.toInt()
        val steel = 0xFF37474F.toInt()
        val x = b.x; val y = b.y; val ww = b.ww; val hh = b.hh
        val swing = if (b.throwWind > 0f) (1f - b.throwWind / 0.8f).coerceIn(0f, 1f) else 0f

        // гусеницы
        paint.color = 0xFF212121.toInt()
        c.drawRect(x, y + hh * 0.72f, x + ww, y + hh * 1.00f, paint)
        paint.color = steel
        c.drawRect(x + px * 2f, y + hh * 0.78f, x + ww - px * 2f, y + hh * 0.94f, paint)
        // катки
        paint.color = 0xFF455A64.toInt()
        var wr = 0
        while (wr < 6) {
            val wx10 = x + px * 6f + wr * (ww - px * 12f) / 5f
            c.drawCircle(wx10, y + hh * 0.86f, px * 2.6f, paint)
            wr++
        }

        // корпус
        paint.color = yellowD
        c.drawRect(x + px, y + hh * 0.36f, x + ww - px, y + hh * 0.74f, paint)
        paint.color = yellow
        c.drawRect(x + px * 3f, y + hh * 0.40f, x + ww - px * 3f, y + hh * 0.70f, paint)

        // кабина
        paint.color = yellowD
        c.drawRect(x + ww * 0.10f, y + hh * 0.10f, x + ww * 0.46f, y + hh * 0.40f, paint)
        paint.color = yellow
        c.drawRect(x + ww * 0.13f, y + hh * 0.13f, x + ww * 0.43f, y + hh * 0.37f, paint)
        // стекло
        paint.color = 0x8842A5F5.toInt()
        c.drawRect(x + ww * 0.18f, y + hh * 0.17f, x + ww * 0.38f, y + hh * 0.33f, paint)
        paint.color = 0xCCE3F2FD.toInt()
        c.drawRect(x + ww * 0.20f, y + hh * 0.19f, x + ww * 0.27f, y + hh * 0.24f, paint)

        // стрела и ковш
        val pivotX = x + ww * 0.72f
        val pivotY = y + hh * 0.34f
        // угол стрелы: поднимается при замахе и падает в удар
        val armTop = hh * (0.60f - swing * 0.45f)
        val dirSign = if (b.dir > 0) 1f else -1f
        val tipX = pivotX + dirSign * px * 16f
        val tipY = pivotY - armTop

        paint.color = steel
        // нижняя часть стрелы
        c.drawRect(min(pivotX, tipX) - px * 2f, min(pivotY, tipY) - px * 2f,
            max(pivotX, tipX) + px * 2f, max(pivotY, tipY) + px * 2f, paint)
        paint.color = yellowD
        c.drawRect(min(pivotX, tipX) - px * 1.2f, min(pivotY, tipY) - px * 1.2f,
            max(pivotX, tipX) + px * 1.2f, max(pivotY, tipY) + px * 1.2f, paint)

        // гидроцилиндр
        paint.color = 0xFFBDBDBD.toInt()
        c.drawRect(min(pivotX, pivotX + dirSign * px * 8f) - px * 0.8f, pivotY - armTop * 0.5f,
            max(pivotX, pivotX + dirSign * px * 8f) + px * 0.8f, pivotY - armTop * 0.5f + px * 2f, paint)

        // ковш
        paint.color = steel
        c.drawCircle(tipX, tipY, px * 7f, paint)
        paint.color = 0xFF616161.toInt()
        c.drawCircle(tipX, tipY, px * 6f, paint)
        // зубья ковша
        paint.color = 0xFFE0E0E0.toInt()
        for (k in -1..1) {
            val tx9 = tipX + k * px * 3.4f
            c.drawRect(tx9 - px * 0.7f, tipY + px * 5f, tx9 + px * 0.7f, tipY + px * 8.5f, paint)
        }

        // мигалка
        paint.color = if (((animT * 2).toInt() % 2) == 0) 0xFFFF1744.toInt() else 0x55FF1744
        c.drawCircle(x + ww * 0.28f, y + hh * 0.06f, px * 2.4f, paint)
    }

    // ─────────────── босс МЕДВЕДЬ (5 уровень) ───────────────
    private fun drawBearBoss(c: Canvas, b: Boss) {
        val flash = b.hurtFlash > 0f && ((b.hurtFlash * 20).toInt() % 2 == 0)
        val fur = if (flash) Color.WHITE else 0xFF4E342E.toInt()
        val furDark = 0xFF2B1B14.toInt()
        val face = if (flash) Color.WHITE else 0xFF8D6E63.toInt()
        val x = b.x; val y = b.y; val ww = b.ww; val hh = b.hh
        val rear = if (b.throwWind > 0f) (1f - b.throwWind / 0.7f).coerceIn(0f, 1f) else 0f
        val lift = rear * hh * 0.18f

        // задние лапы
        paint.color = furDark
        c.drawRect(x + ww * 0.10f, y + hh * 0.76f - lift, x + ww * 0.36f, y + hh * 1.06f - lift, paint)
        c.drawRect(x + ww * 0.64f, y + hh * 0.76f - lift, x + ww * 0.90f, y + hh * 1.06f - lift, paint)
        paint.color = 0xFF1A0F09.toInt()
        c.drawRect(x + ww * 0.06f, y + hh * 1.02f - lift, x + ww * 0.40f, y + hh * 1.10f - lift, paint)
        c.drawRect(x + ww * 0.60f, y + hh * 1.02f - lift, x + ww * 0.94f, y + hh * 1.10f - lift, paint)

        // туловище
        paint.color = furDark
        c.drawCircle(x + ww * 0.5f, y + hh * 0.58f - lift, ww * 0.50f, paint)
        paint.color = fur
        c.drawCircle(x + ww * 0.5f, y + hh * 0.58f - lift, ww * 0.45f, paint)
        // живот
        paint.color = face
        c.drawCircle(x + ww * 0.5f, y + hh * 0.65f - lift, ww * 0.26f, paint)

        // передние лапы: подняты в замахе
        val armY = y + hh * (0.34f - rear * 0.10f) - lift
        val armH = hh * (0.34f + rear * 0.22f)
        paint.color = furDark
        c.drawRect(x - px * 4f, armY, x + px * 6f, armY + armH, paint)
        c.drawRect(x + ww - px * 6f, armY, x + ww + px * 4f, armY + armH, paint)
        // когти
        paint.color = Color.WHITE
        for (k in 0 until 3) {
            c.drawRect(x - px * 3f + k * px * 2.6f, armY + armH, x - px * 1.8f + k * px * 2.6f, armY + armH + px * 3f, paint)
            c.drawRect(x + ww + px * 2.4f - k * 2.6f * px, armY + armH, x + ww + px * 3.6f - k * 2.6f * px, armY + armH + px * 3f, paint)
        }

        // голова
        paint.color = furDark
        c.drawCircle(x + ww * 0.5f, y + hh * 0.20f - lift, ww * 0.30f, paint)
        paint.color = fur
        c.drawCircle(x + ww * 0.5f, y + hh * 0.20f - lift, ww * 0.26f, paint)
        // уши
        paint.color = fur
        c.drawCircle(x + ww * 0.30f, y + hh * 0.02f - lift, px * 4f, paint)
        c.drawCircle(x + ww * 0.70f, y + hh * 0.02f - lift, px * 4f, paint)
        paint.color = face
        c.drawCircle(x + ww * 0.30f, y + hh * 0.02f - lift, px * 2.2f, paint)
        c.drawCircle(x + ww * 0.70f, y + hh * 0.02f - lift, px * 2.2f, paint)
        // морда
        paint.color = face
        c.drawCircle(x + ww * 0.5f, y + hh * 0.28f - lift, ww * 0.14f, paint)
        // нос
        paint.color = 0xFF1A0F09.toInt()
        c.drawCircle(x + ww * 0.5f, y + hh * 0.25f - lift, px * 2f, paint)
        // глаза
        paint.color = C_BLACK
        c.drawCircle(x + ww * 0.40f, y + hh * 0.15f - lift, px * 1.6f, paint)
        c.drawCircle(x + ww * 0.60f, y + hh * 0.15f - lift, px * 1.6f, paint)
        paint.color = Color.WHITE
        c.drawCircle(x + ww * 0.40f + px * 0.5f, y + hh * 0.15f - lift - px * 0.5f, px * 0.6f, paint)
        c.drawCircle(x + ww * 0.60f + px * 0.5f, y + hh * 0.15f - lift - px * 0.5f, px * 0.6f, paint)
        // рык при замахе
        if (rear > 0.3f) {
            paint.color = 0xFF8B0000.toInt()
            c.drawRect(x + ww * 0.42f, y + hh * 0.32f - lift, x + ww * 0.58f, y + hh * 0.38f - lift, paint)
            paint.color = Color.WHITE
            c.drawRect(x + ww * 0.44f, y + hh * 0.325f - lift, x + ww * 0.47f, y + hh * 0.355f - lift, paint)
            c.drawRect(x + ww * 0.53f, y + hh * 0.325f - lift, x + ww * 0.56f, y + hh * 0.355f - lift, paint)
        }
    }

    // ─────────────── босс СКОРПИОН (18 уровень) ───────────────
    private fun drawScorpionBoss(c: Canvas, b: Boss) {
        val flash = b.hurtFlash > 0f && ((b.hurtFlash * 20).toInt() % 2 == 0)
        val shell = if (flash) Color.WHITE else 0xFFBF8F30.toInt()
        val shellDark = 0xFF6D4C1E.toInt()
        val x = b.x; val y = b.y; val ww = b.ww; val hh = b.hh
        val tailUp = if (b.throwWind > 0f) (1f - b.throwWind / 0.6f).coerceIn(0f, 1f) else 0f

        // лапы
        paint.color = shellDark
        for (k in 0 until 4) {
            val lx6 = x + ww * (0.20f + k * 0.20f)
            val wig = sin(b.legPhase * 2f + k) * px * 1.5f
            c.drawRect(lx6 - px * 0.7f, y + hh * 0.66f, lx6 + px * 0.7f, y + hh * 0.98f + wig, paint)
        }

        // хвост-дуга с жалом
        paint.color = shellDark
        val tailBaseX = x + ww * 0.88f
        var seg2 = 0
        while (seg2 < 6) {
            val t = seg2 / 6f
            val tx6 = tailBaseX + t * px * 10f
            val ty6 = y + hh * 0.55f - t * hh * (0.55f + tailUp * 0.30f)
            c.drawCircle(tx6, ty6, px * (3.4f - t * 1.4f), paint)
            seg2++
        }
        // жало
        val stingX = tailBaseX + px * 11f
        val stingY = y + hh * 0.55f - hh * (0.55f + tailUp * 0.30f)
        paint.color = 0xFF8B0000.toInt()
        c.drawRect(stingX - px * 1.4f, stingY - px * 1.4f, stingX + px * 1.4f, stingY + px * 3.4f, paint)
        paint.color = Color.WHITE
        c.drawRect(stingX - px * 0.5f, stingY + px * 3.4f, stingX + px * 0.5f, stingY + px * 5.2f, paint)

        // туловище
        paint.color = shellDark
        c.drawCircle(x + ww * 0.5f, y + hh * 0.55f, ww * 0.46f, paint)
        paint.color = shell
        c.drawCircle(x + ww * 0.5f, y + hh * 0.55f, ww * 0.41f, paint)
        // сегменты
        paint.color = shellDark
        c.drawRect(x + ww * 0.20f, y + hh * 0.44f, x + ww * 0.80f, y + hh * 0.48f, paint)
        c.drawRect(x + ww * 0.22f, y + hh * 0.62f, x + ww * 0.78f, y + hh * 0.66f, paint)

        // клешни впереди
        paint.color = shellDark
        c.drawCircle(x + px * 2f, y + hh * 0.42f, px * 6f, paint)
        c.drawCircle(x + ww - px * 2f, y + hh * 0.42f, px * 6f, paint)
        paint.color = shell
        c.drawCircle(x + px * 2f, y + hh * 0.42f, px * 4.6f, paint)
        c.drawCircle(x + ww - px * 2f, y + hh * 0.42f, px * 4.6f, paint)
        // раскрытие клешней
        val open2 = if (b.throwWind > 0f) px * 3.5f else px * 1.5f
        paint.color = shellDark
        c.drawRect(x - px * 2f, y + hh * 0.42f - open2, x + px * 5f, y + hh * 0.42f - open2 + px * 2f, paint)
        c.drawRect(x + ww - px * 5f, y + hh * 0.42f + open2 - px * 2f, x + ww + px * 2f, y + hh * 0.42f + open2, paint)

        // глаза
        paint.color = C_BLACK
        c.drawCircle(x + ww * 0.42f, y + hh * 0.24f, px * 2f, paint)
        c.drawCircle(x + ww * 0.58f, y + hh * 0.24f, px * 2f, paint)
        paint.color = 0xFFFFD54F.toInt()
        c.drawCircle(x + ww * 0.42f, y + hh * 0.24f, px * 1f, paint)
        c.drawCircle(x + ww * 0.58f, y + hh * 0.24f, px * 1f, paint)
    }

    // ─────────────── босс КОМАР (42 уровень) ───────────────
    private fun drawMosquitoBoss(c: Canvas, b: Boss) {
        val flash = b.hurtFlash > 0f && ((b.hurtFlash * 20).toInt() % 2 == 0)
        val bodyC = if (flash) Color.WHITE else 0xFF37474F.toInt()
        val bodyL = if (flash) Color.WHITE else 0xFF546E7A.toInt()
        val x = b.x; val y = b.y; val ww = b.ww; val hh = b.hh
        val cx6 = x + ww / 2f
        val cy6 = y + hh * 0.5f

        // крылья — быстро машут
        val wing = sin(animT * 34f) * px * 5f
        paint.color = 0x99E1F5FE.toInt()
        c.drawRect(cx6 - px * 20f, cy6 - px * 4f + wing, cx6 - px * 2f, cy6 + px * 3f, paint)
        c.drawRect(cx6 + px * 2f, cy6 - px * 4f - wing, cx6 + px * 20f, cy6 + px * 3f, paint)
        paint.color = 0x55B3E5FC.toInt()
        c.drawRect(cx6 - px * 16f, cy6 - px * 2f, cx6 - px * 4f, cy6 + px * 6f + wing, paint)
        c.drawRect(cx6 + px * 4f, cy6 - px * 2f, cx6 + px * 16f, cy6 + px * 6f - wing, paint)

        // лапки
        paint.color = 0xFF212121.toInt()
        for (k in 0 until 3) {
            val lx7 = cx6 + (k - 1) * px * 5f
            c.drawRect(lx7 - px * 0.8f, cy6 + px * 2f, lx7 + px * 0.8f, cy6 + px * 11f, paint)
        }

        // брюшко полосатое
        paint.color = bodyC
        c.drawCircle(cx6, cy6 + hh * 0.10f, ww * 0.34f, paint)
        paint.color = bodyL
        for (k in 0 until 3) {
            c.drawRect(cx6 - ww * 0.30f, cy6 + hh * (0.02f + k * 0.10f), cx6 + ww * 0.30f, cy6 + hh * (0.06f + k * 0.10f), paint)
        }

        // грудь и голова
        paint.color = bodyC
        c.drawCircle(cx6, cy6 - hh * 0.20f, ww * 0.22f, paint)
        paint.color = bodyL
        c.drawCircle(cx6, cy6 - hh * 0.28f, ww * 0.15f, paint)

        // хоботок
        val stingK = if (b.throwWind > 0f) (1f - b.throwWind / 0.5f) else 0f
        paint.color = 0xFF212121.toInt()
        c.drawRect(cx6 - px * 1f, cy6 - hh * 0.30f, cx6 + px * 1f, cy6 + hh * (0.35f + stingK * 0.45f), paint)
        paint.color = 0xFF424242.toInt()
        c.drawRect(cx6 - px * 0.5f, cy6 + hh * 0.35f, cx6 + px * 0.5f, cy6 + hh * (0.45f + stingK * 0.45f), paint)

        // глаза — красные, фасеточные
        val glow2 = 0.75f + 0.25f * sin(b.phase * 6f)
        paint.color = 0x66FF1744
        c.drawCircle(cx6 - ww * 0.10f, cy6 - hh * 0.30f, px * 5f * glow2, paint)
        c.drawCircle(cx6 + ww * 0.10f, cy6 - hh * 0.30f, px * 5f * glow2, paint)
        paint.color = 0xFFFF1744.toInt()
        c.drawCircle(cx6 - ww * 0.10f, cy6 - hh * 0.30f, px * 2.6f * glow2, paint)
        c.drawCircle(cx6 + ww * 0.10f, cy6 - hh * 0.30f, px * 2.6f * glow2, paint)
        paint.color = Color.WHITE
        c.drawCircle(cx6 - ww * 0.10f - px, cy6 - hh * 0.30f - px, px * 0.9f, paint)
        c.drawCircle(cx6 + ww * 0.10f - px, cy6 - hh * 0.30f - px, px * 0.9f, paint)
    }

    // ─────────────── босс КРОТ (36 уровень, шахта) ───────────────
    private fun drawMoleBoss(c: Canvas, b: Boss) {
        val flash = b.hurtFlash > 0f && ((b.hurtFlash * 20).toInt() % 2 == 0)
        val fur = if (flash) Color.WHITE else 0xFF4E342E.toInt()
        val furDark = 0xFF2B1B14.toInt()
        val pink = if (flash) Color.WHITE else 0xFFEF9A9A.toInt()
        val x = b.x; val y = b.y; val ww = b.ww; val hh = b.hh

        // холм земли при выныривании
        if (b.rising > 0f) {
            paint.color = 0xFF3E2723.toInt()
            val mound = (b.rising / 0.55f) * b.hh * 0.55f
            c.drawCircle(x + ww / 2f, groundY, ww * 0.55f, paint)
            paint.color = 0xFF5D4037.toInt()
            c.drawCircle(x + ww / 2f, groundY - mound * 0.3f, ww * 0.45f, paint)
        }

        // тело — груша
        paint.color = furDark
        c.drawCircle(x + ww * 0.5f, y + hh * 0.62f, ww * 0.48f, paint)
        paint.color = fur
        c.drawCircle(x + ww * 0.5f, y + hh * 0.62f, ww * 0.43f, paint)

        // брюшко
        paint.color = 0xFF6D4C41.toInt()
        c.drawCircle(x + ww * 0.5f, y + hh * 0.72f, ww * 0.26f, paint)

        // передние лапы-лопаты
        paint.color = furDark
        c.drawRect(x - px * 2f, y + hh * 0.58f, x + px * 5f, y + hh * 0.74f, paint)
        c.drawRect(x + ww - px * 5f, y + hh * 0.58f, x + ww + px * 2f, y + hh * 0.74f, paint)
        // когти
        paint.color = 0xFFE0E0E0.toInt()
        for (k in 0 until 3) {
            c.drawRect(x - px * 1.6f + k * px * 2.2f, y + hh * 0.72f, x - px * 0.6f + k * px * 2.2f, y + hh * 0.82f, paint)
            c.drawRect(x + ww - px * 1.4f + k * px * 2.2f, y + hh * 0.72f, x + ww - px * 0.4f + k * px * 2.2f, y + hh * 0.82f, paint)
        }

        // голова
        paint.color = furDark
        c.drawCircle(x + ww * 0.5f, y + hh * 0.30f, ww * 0.36f, paint)
        paint.color = fur
        c.drawCircle(x + ww * 0.5f, y + hh * 0.30f, ww * 0.32f, paint)

        // морда-пятачок
        paint.color = pink
        c.drawCircle(x + ww * 0.5f, y + hh * 0.36f, ww * 0.14f, paint)
        paint.color = 0xFF8D3B3B.toInt()
        c.drawCircle(x + ww * 0.44f, y + hh * 0.36f, px * 1.1f, paint)
        c.drawCircle(x + ww * 0.56f, y + hh * 0.36f, px * 1.1f, paint)

        // глаза — слепые, мутно-белые
        paint.color = 0xFFE8E8E8.toInt()
        c.drawCircle(x + ww * 0.38f, y + hh * 0.20f, px * 2.6f, paint)
        c.drawCircle(x + ww * 0.62f, y + hh * 0.20f, px * 2.6f, paint)
        paint.color = 0xFF9E9E9E.toInt()
        c.drawCircle(x + ww * 0.38f, y + hh * 0.20f, px * 1.2f, paint)
        c.drawCircle(x + ww * 0.62f, y + hh * 0.20f, px * 1.2f, paint)

        // зубы
        paint.color = 0xFFFAFAFA.toInt()
        c.drawRect(x + ww * 0.42f, y + hh * 0.42f, x + ww * 0.45f, y + hh * 0.49f, paint)
        c.drawRect(x + ww * 0.55f, y + hh * 0.42f, x + ww * 0.58f, y + hh * 0.49f, paint)

        // земля, летящая при выныривании
        if (b.rising > 0.2f) {
            paint.color = 0xFF6D4C41.toInt()
            for (k in 0 until 6) {
                val ang = k * 1.05f
                val rr6 = (1f - b.rising / 0.55f) * ww * 0.7f
                c.drawCircle(x + ww / 2f + cos(ang) * rr6, y + hh - sin(ang) * rr6 * 0.6f, px * 1.6f, paint)
            }
        }
    }

    // ─────────────── босс КРОКОДИЛ (42 уровень, болото) ───────────────
    private fun drawCrocBoss(c: Canvas, b: Boss) {
        val flash = b.hurtFlash > 0f && ((b.hurtFlash * 20).toInt() % 2 == 0)
        val skin = if (flash) Color.WHITE else 0xFF33691E.toInt()
        val darkSkin = 0xFF1B3A10.toInt()
        val belly = if (flash) Color.WHITE else 0xFF9CCC65.toInt()
        val x = b.x; val y = b.y; val ww = b.ww; val hh = b.hh

        // тело и хвост
        paint.color = darkSkin
        c.drawRect(x - px * 10f, y + hh * 0.35f, x, y + hh * 0.78f, paint)
        paint.color = skin
        c.drawRect(x - px * 9f, y + hh * 0.40f, x + ww * 0.5f, y + hh * 0.74f, paint)

        // брюхо
        paint.color = belly
        c.drawRect(x, y + hh * 0.60f, x + ww, y + hh * 0.76f, paint)

        // тело
        paint.color = darkSkin
        c.drawRect(x - px, y + hh * 0.18f - px, x + ww + px, y + hh * 0.78f + px, paint)
        paint.color = skin
        c.drawRect(x, y + hh * 0.20f, x + ww, y + hh * 0.76f, paint)

        // гребень на спине
        paint.color = darkSkin
        var i2 = 0
        while (i2 < 6) {
            val gx3 = x + ww * (0.08f + i2 * 0.16f)
            c.drawRect(gx3, y + hh * 0.10f, gx3 + px * 3f, y + hh * 0.24f, paint)
            i2++
        }

        // лапы
        paint.color = darkSkin
        c.drawRect(x + ww * 0.12f, y + hh * 0.72f, x + ww * 0.30f, y + hh * 0.95f, paint)
        c.drawRect(x + ww * 0.70f, y + hh * 0.72f, x + ww * 0.88f, y + hh * 0.95f, paint)

        // пасть: открыта в момент броска
        val open = b.throwWind > 0f
        val jawH = if (open) hh * 0.34f else hh * 0.10f
        // морда
        paint.color = darkSkin
        c.drawRect(x + ww * 0.60f - px, y + hh * 0.12f - px, x + ww + px * 6f, y + hh * 0.34f + px, paint)
        paint.color = skin
        c.drawRect(x + ww * 0.60f, y + hh * 0.14f, x + ww + px * 5f, y + hh * 0.32f, paint)
        // нижняя челюсть
        paint.color = skin
        c.drawRect(x + ww * 0.60f, y + hh * 0.32f + jawH * 0.2f, x + ww + px * 5f, y + hh * 0.36f + jawH, paint)
        // пасть внутри
        if (open) {
            paint.color = 0xFF7B1FA2.toInt()
            c.drawRect(x + ww * 0.60f, y + hh * 0.32f, x + ww + px * 4f, y + hh * 0.36f + jawH * 0.8f, paint)
            // зубы
            paint.color = 0xFFFAFAFA.toInt()
            var t2 = 0
            while (t2 < 5) {
                val tx3 = x + ww * 0.66f + t2 * px * 5f
                c.drawRect(tx3, y + hh * 0.32f, tx3 + px * 1.6f, y + hh * 0.32f + hh * 0.10f, paint)
                t2++
            }
        } else {
            // линия сомкнутой пасти
            paint.color = darkSkin
            c.drawRect(x + ww * 0.60f, y + hh * 0.31f, x + ww + px * 5f, y + hh * 0.34f, paint)
        }

        // глаз
        paint.color = 0xFFFFEB3B.toInt()
        c.drawRect(x + ww * 0.74f, y + hh * 0.14f, x + ww * 0.86f, y + hh * 0.24f, paint)
        paint.color = C_BLACK
        c.drawRect(x + ww * 0.78f, y + hh * 0.14f, x + ww * 0.82f, y + hh * 0.24f, paint)

        // пластины на спине
        paint.color = darkSkin
        var p2 = 0
        while (p2 < 8) {
            val pxx = x + ww * (0.05f + p2 * 0.11f)
            c.drawRect(pxx, y + hh * 0.28f, pxx + px * 2f, y + hh * 0.40f, paint)
            p2++
        }
    }

    // ─────────────── босс ГОЛЕМ (30 уровень, вулкан) ───────────────
    private fun drawGolemBoss(c: Canvas, b: Boss) {
        val flash = b.hurtFlash > 0f && ((b.hurtFlash * 20).toInt() % 2 == 0)
        val rock = if (flash) Color.WHITE else 0xFF3E2723.toInt()
        val crack = if (flash) Color.YELLOW else 0xFFFF6D00.toInt()
        val hot = if (flash) Color.WHITE else 0xFFFFC400.toInt()
        val x = b.x; val y = b.y; val ww = b.ww; val hh = b.hh
        val sway = sin(b.legPhase * 0.6f) * px * 1.5f

        // ноги
        paint.color = 0xFF2A1810.toInt()
        c.drawRect(x + ww * 0.12f, y + hh * 0.72f, x + ww * 0.34f, y + hh * 1.06f, paint)
        c.drawRect(x + ww * 0.66f, y + hh * 0.72f, x + ww * 0.88f, y + hh * 1.06f, paint)
        // ступни
        c.drawRect(x + ww * 0.06f, y + hh * 1.02f, x + ww * 0.40f, y + hh * 1.12f, paint)
        c.drawRect(x + ww * 0.60f, y + hh * 1.02f, x + ww * 0.94f, y + hh * 1.12f, paint)

        // корпус — глыбы
        paint.color = 0xFF1A0F09.toInt()
        c.drawRect(x - px, y + hh * 0.16f - px, x + ww + px, y + hh * 0.80f + px, paint)
        paint.color = rock
        c.drawRect(x, y + hh * 0.18f, x + ww, y + hh * 0.78f, paint)
        // верхняя глыба
        paint.color = 0xFF21120B.toInt()
        c.drawRect(x + ww * 0.14f - px, y - px, x + ww * 0.86f + px, y + hh * 0.32f + px, paint)
        paint.color = 0xFF4E342E.toInt()
        c.drawRect(x + ww * 0.16f, y, x + ww * 0.84f, y + hh * 0.30f, paint)

        // раскалённые трещины
        paint.color = crack
        c.drawRect(x + ww * 0.30f, y + hh * 0.30f, x + ww * 0.36f, y + hh * 0.62f, paint)
        c.drawRect(x + ww * 0.34f, y + hh * 0.46f, x + ww * 0.58f, y + hh * 0.51f, paint)
        c.drawRect(x + ww * 0.70f, y + hh * 0.24f, x + ww * 0.75f, y + hh * 0.54f, paint)
        paint.color = hot
        c.drawRect(x + ww * 0.32f, y + hh * 0.34f, x + ww * 0.35f, y + hh * 0.58f, paint)

        // плечи
        paint.color = rock
        c.drawCircle(x + ww * 0.10f, y + hh * 0.30f, px * 6f, paint)
        c.drawCircle(x + ww * 0.90f, y + hh * 0.30f, px * 6f, paint)

        // руки
        paint.color = 0xFF2A1810.toInt()
        c.drawRect(x - px * 5f, y + hh * 0.32f, x + px * 3f, y + hh * 0.62f + sway, paint)
        c.drawRect(x + ww - px * 3f, y + hh * 0.32f, x + ww + px * 5f, y + hh * 0.62f - sway, paint)

        // раскалённые глаза
        val glow = 0.7f + 0.3f * sin(b.phase * 4f)
        paint.color = 0x66FF3D00
        c.drawCircle(x + ww * 0.38f, y + hh * 0.42f, px * 4.5f * glow, paint)
        c.drawCircle(x + ww * 0.62f, y + hh * 0.42f, px * 4.5f * glow, paint)
        paint.color = 0xFFFFB300.toInt()
        c.drawCircle(x + ww * 0.38f, y + hh * 0.42f, px * 2f * glow, paint)
        c.drawCircle(x + ww * 0.62f, y + hh * 0.42f, px * 2f * glow, paint)
        paint.color = Color.WHITE
        c.drawCircle(x + ww * 0.38f, y + hh * 0.42f, px * 0.8f, paint)
        c.drawCircle(x + ww * 0.62f, y + hh * 0.42f, px * 0.8f, paint)

        // клубы жара над головой
        for (i in 0 until 4) {
            val hy2 = y - px * (3f + i * 4f) - (animT * 20f % px) 
            paint.color = 0x33FF5722.toInt()
            c.drawCircle(x + ww / 2f + sin(animT * 2f + i) * px * 3f, hy2, px * (3f + i), paint)
        }
    }

    // ─────────────── босс ПАУК (24 уровень) ───────────────
    private fun drawSpiderBoss(c: Canvas, b: Boss) {
        val body = if (b.hurtFlash > 0f) 0xFFFF6B6B.toInt() else 0xFF2A1B3D.toInt()
        val dark = 0xFF120A1C.toInt()
        val cx = b.x + b.ww / 2f
        val cy = b.y + b.hh * 0.55f

        // нить, на которой висит паук
        paint.color = 0x66FFFFFF
        c.drawRect(cx - px * 0.5f, 0f, cx + px * 0.5f, b.y, paint)

        // восемь лап
        paint.color = dark
        for (i in 0 until 8) {
            val side = if (i < 4) -1 else 1
            val k = i % 4
            val swing = sin(b.legPhase + i * 0.7f) * px * 2.5f
            val lx = cx + side * (b.ww * 0.30f + k * px * 2.2f)
            val ly = cy - px * 3f + k * px * 3.2f + swing
            // бедро
            c.drawRect(
                min(lx, cx + side * px * 2f) - px * 0.9f,
                ly - px * 0.9f,
                max(lx, cx + side * px * 2f) + px * 0.9f,
                ly + px * 0.9f, paint
            )
            // голень вниз
            val fx2 = lx + side * px * 4f
            c.drawRect(
                min(lx, fx2) - px * 0.7f, ly,
                max(lx, fx2) + px * 0.7f, ly + px * 6.5f, paint
            )
        }

        // брюшко
        paint.color = dark
        c.drawCircle(cx, cy + b.hh * 0.20f, b.ww * 0.34f, paint)
        paint.color = body
        c.drawCircle(cx, cy + b.hh * 0.20f, b.ww * 0.30f, paint)
        // узор на брюшке
        paint.color = 0xFF7B1FA2.toInt()
        c.drawCircle(cx, cy + b.hh * 0.20f, b.ww * 0.13f, paint)
        paint.color = 0xFFE040FB.toInt()
        c.drawCircle(cx, cy + b.hh * 0.20f, b.ww * 0.06f, paint)

        // голова
        paint.color = dark
        c.drawCircle(cx, cy - b.hh * 0.18f, b.ww * 0.26f, paint)
        paint.color = body
        c.drawCircle(cx, cy - b.hh * 0.18f, b.ww * 0.22f, paint)

        // красные светящиеся глаза
        val eyeY = cy - b.hh * 0.22f
        val pulse = 0.75f + 0.25f * sin(b.phase * 5f)
        paint.color = 0x55FF0000
        c.drawCircle(cx - b.ww * 0.09f, eyeY, b.ww * 0.11f * pulse, paint)
        c.drawCircle(cx + b.ww * 0.09f, eyeY, b.ww * 0.11f * pulse, paint)
        paint.color = 0xFFFF2020.toInt()
        c.drawCircle(cx - b.ww * 0.09f, eyeY, b.ww * 0.055f * pulse, paint)
        c.drawCircle(cx + b.ww * 0.09f, eyeY, b.ww * 0.055f * pulse, paint)
        paint.color = 0xFFFFD0D0.toInt()
        c.drawCircle(cx - b.ww * 0.09f, eyeY - b.ww * 0.015f, b.ww * 0.020f, paint)
        c.drawCircle(cx + b.ww * 0.09f, eyeY - b.ww * 0.015f, b.ww * 0.020f, paint)

        // клыки
        paint.color = 0xFFEDE7F6.toInt()
        c.drawRect(cx - b.ww * 0.06f, eyeY + b.ww * 0.06f, cx - b.ww * 0.02f, eyeY + b.ww * 0.14f, paint)
        c.drawRect(cx + b.ww * 0.02f, eyeY + b.ww * 0.06f, cx + b.ww * 0.06f, eyeY + b.ww * 0.14f, paint)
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
        // ── ЭКСКАВАТОР (66 уровень, стройка) ──
        if (b.kind == 11) {
            drawExcavatorBoss(c, b)
            return
        }
        // ── МЕДВЕДЬ (5 уровень, лето) ──
        if (b.kind == 8) {
            drawBearBoss(c, b)
            return
        }
        // ── СКОРПИОН (18 уровень, пустыня) ──
        if (b.kind == 9) {
            drawScorpionBoss(c, b)
            return
        }
        // ── КОМАР (42 уровень, болото) ──
        if (b.kind == 10) {
            drawMosquitoBoss(c, b)
            return
        }
        // ── КРОТ (36 уровень, шахта) ──
        if (b.kind == 7) {
            if (!b.buried) drawMoleBoss(c, b)
            return
        }
        // ── КРОКОДИЛ (42 уровень, болото) ──
        if (b.kind == 5) {
            drawCrocBoss(c, b)
            return
        }
        // ── ГОЛЕМ (30 уровень, вулкан) ──
        if (b.kind == 4) {
            drawGolemBoss(c, b)
            return
        }
        // ── ПАУК (24 уровень, пещера) ──
        if (b.kind == 3) {
            drawSpiderBoss(c, b)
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

        // облачко от двойного прыжка — под ногами, расходится и тает
        if (airJumpFx > 0f) {
            val k = 1f - airJumpFx
            val cx = hx + heroW / 2f
            val cy = hy + heroH + px * (2f + k * 6f)
            paint.color = ((airJumpFx * 0.75f * 255).toInt()).shl(24) or 0xFFFFFF
            for (i in 0 until 7) {
                val ang = (i / 7f) * 6.2832f
                val rr = px * (2.2f + k * 7f)
                c.drawCircle(cx + cos(ang) * px * k * 10f, cy + sin(ang) * px * k * 5f, rr, paint)
            }
        }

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

    // ─────────────── карта уровней ───────────────
    private var mapScrollX = 0f
    private var mapTouchX = -1f
    private var mapDragged = false

    // позиция точки уровня на карте (в долях ширины и высоты карты)
    // фон карты по номеру мира: 0–11
    private fun mapBg(world: Int): Pair<Int, Int> = when (world) {
        1 -> 0xFFB3E5FC.toInt() to 0xFFE1F5FE.toInt()
        2 -> 0xFFFFE082.toInt() to 0xFFFFF8E1.toInt()
        3 -> 0xFF07060C.toInt() to 0xFF141020.toInt()
        4 -> 0xFF1A0606.toInt() to 0xFF6B1408.toInt()
        5 -> 0xFF140E0A.toInt() to 0xFF2A1C14.toInt()
        6 -> 0xFF5B6B4A.toInt() to 0xFF9AA87A.toInt()
        7 -> 0xFF4A90D9.toInt() to 0xFFB8E0F0.toInt()
        8 -> 0xFF4FC3F7.toInt() to 0xFFFFF9C4.toInt()
        9 -> 0xFF0D1A10.toInt() to 0xFF2E4028.toInt()
        10 -> 0xFF78909C.toInt() to 0xFFCFD8DC.toInt()
        11 -> 0xFF81D4FA.toInt() to 0xFFE1F5FE.toInt()
        else -> 0xFF5C94FC.toInt() to 0xFF88C0FC.toInt()
    }

    private fun mapPoint(i: Int): android.graphics.PointF {
        // шаг в 1.5 раза шире прежнего — станции не липнут друг к другу
        val t = i.toFloat()
        val x = 0.06f + t * 0.52f
        val y = 0.78f + sin(i * 0.62f) * 0.09f
        return android.graphics.PointF(x, y)
    }

    private fun drawStar(c: Canvas, cx: Float, cy: Float, rr: Float, col: Int) {
        val p = android.graphics.Path()
        for (k in 0 until 10) {
            val ang = -Math.PI / 2 + k * Math.PI / 5
            val rad = if (k % 2 == 0) rr else rr * 0.45f
            val px2 = cx + (cos(ang) * rad).toFloat()
            val py2 = cy + (sin(ang) * rad).toFloat()
            if (k == 0) p.moveTo(px2, py2) else p.lineTo(px2, py2)
        }
        p.close()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = px * 0.9f
        paint.color = 0xAA000000.toInt()
        c.drawPath(p, paint)
        paint.style = Paint.Style.FILL
        paint.color = col
        c.drawPath(p, paint)
    }

    private fun drawLevelSelect(c: Canvas) {
        // фон по миру, в котором находится текущий уровень
        val roughLvl = (mapScrollX / (w * 0.60f)).toInt().coerceIn(0, totalLevels - 1) + 1
        val world = worldOf(roughLvl)
        val skyTop: Int; val skyBot: Int
        // цвет фона меняется плавно, пока карту ведут к следующему миру
        val stepW = w * 0.52f * 6f
        val posW = (mapScrollX / stepW).coerceIn(0f, (totalLevels - 1) / 6f)
        val wi = posW.toInt().coerceIn(0, 11)
        val wn = (wi + 1).coerceIn(0, 11)
        val k = posW - wi
        val ca = mapBg(wi); val cb = mapBg(wn)
        fun mix(c1: Int, c2: Int): Int {
            val a = android.graphics.Color.red(c1) + ((android.graphics.Color.red(c2) - android.graphics.Color.red(c1)) * k).toInt()
            val g2 = android.graphics.Color.green(c1) + ((android.graphics.Color.green(c2) - android.graphics.Color.green(c1)) * k).toInt()
            val b2 = android.graphics.Color.blue(c1) + ((android.graphics.Color.blue(c2) - android.graphics.Color.blue(c1)) * k).toInt()
            return android.graphics.Color.rgb(a, g2, b2)
        }
        skyTop = mix(ca.first, cb.first)
        skyBot = mix(ca.second, cb.second)
        val g = android.graphics.LinearGradient(0f, 0f, 0f, h, skyTop, skyBot, android.graphics.Shader.TileMode.CLAMP)
        paint.shader = g
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        val mapW = w * 0.52f * (totalLevels - 1) + w * 0.30f      // виртуальная длина карты
        // клампим прокрутку
        val maxScroll = max(0f, mapW - w * 0.86f)
        mapScrollX = mapScrollX.coerceIn(0f, maxScroll)

        // дорожка на карте
        val path = android.graphics.Path()
        var startedP = false
        for (i in 0 until totalLevels) {
            val p = mapPoint(i)
            val sx = p.x * w - mapScrollX
            val sy = p.y * h
            if (!startedP) { path.moveTo(sx, sy); startedP = true } else path.lineTo(sx, sy)
        }
        // тропинка: тёмная основа, полотно, пунктир
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = px * 14f
        paint.color = 0x55000000
        c.drawPath(path, paint)
        paint.strokeWidth = px * 11f
        paint.color = 0xFF8D6E45.toInt()
        c.drawPath(path, paint)
        paint.strokeWidth = px * 7f
        paint.color = 0xFFD9B47C.toInt()
        c.drawPath(path, paint)
        paint.strokeWidth = px * 2.2f
        paint.color = 0xFF8A6A40.toInt()
        paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(px * 3.4f, px * 3.6f), 0f)
        c.drawPath(path, paint)
        paint.pathEffect = null
        paint.strokeCap = Paint.Cap.BUTT
        paint.style = Paint.Style.FILL

        levelButtons.clear()
        val r = px * 11f
        for (i in 0 until totalLevels) {
            val p = mapPoint(i)
            val sx = p.x * w - mapScrollX
            val sy = p.y * h
            if (sx < -r * 3f || sx > w + r * 3f) {
                levelButtons.add(RectF(sx - r, sy - r, sx + r, sy + r))
                continue
            }
            val open = i + 1 <= maxUnlocked
            val isCur = i + 1 == level
            levelButtons.add(RectF(sx - r, sy - r, sx + r, sy + r))

            // ── станция: каменная платформа с толстым бортиком ──
            val rimColor = when {
                !open -> 0xFF5A4A6B.toInt()
                isCur -> 0xFF00C853.toInt()
                else -> 0xFF7E57C2.toInt()
            }
            val innerColor = when {
                !open -> 0xFF2E2438.toInt()
                isCur -> 0xFF1B5E20.toInt()
                else -> 0xFF2A1F3D.toInt()
            }
            // тень под платформой
            paint.color = 0x66000000
            c.drawCircle(sx, sy + px * 4f, r * 1.02f, paint)
            // бортик
            paint.color = C_BLACK
            c.drawCircle(sx, sy, r + px * 2.2f, paint)
            paint.color = rimColor
            c.drawCircle(sx, sy, r + px * 1.2f, paint)
            // светлый скос бортика
            paint.color = 0x55FFFFFF
            c.drawCircle(sx - r * 0.15f, sy - r * 0.25f, r * 1.05f, paint)
            paint.color = rimColor
            c.drawCircle(sx, sy, r, paint)
            // внутреннее поле
            paint.color = C_BLACK
            c.drawCircle(sx, sy, r * 0.78f, paint)
            paint.color = innerColor
            c.drawCircle(sx, sy, r * 0.72f, paint)
            // блик
            paint.color = 0x33FFFFFF
            c.drawCircle(sx - r * 0.28f, sy - r * 0.30f, r * 0.34f, paint)

            paint.textAlign = Paint.Align.CENTER
            if (open) {
                val ts = px * 7f
                paint.color = C_BLACK
                paint.textSize = ts
                c.drawText("${i + 1}", sx + px * 0.35f, sy + px * 2.6f, paint)
                paint.color = if (isCur) 0xFFFFFFFF.toInt() else 0xFFFFC107.toInt()
                c.drawText("${i + 1}", sx, sy + px * 2.3f, paint)
            } else {
                // крест вместо замка
                paint.color = 0xFFD32F2F.toInt()
                c.drawRect(sx - r * 0.55f, sy - r * 0.14f, sx + r * 0.55f, sy + r * 0.14f, paint)
                c.drawRect(sx - r * 0.14f, sy - r * 0.55f, sx + r * 0.14f, sy + r * 0.55f, paint)
            }

            // три звезды над станцией, как в вашем примере
            val starY = sy - r - px * 5.5f
            val starR = px * 3.2f
            for (k in 0 until 3) {
                val stx = sx + (k - 1) * starR * 2.4f
                drawStar(c, stx, starY, starR, if (isCur && k < 2) 0xFFFFC107.toInt() else 0x66FFFFFF)
            }

            // боссуровни: кружок с иконкой босса внутри
            val isBoss = (i + 1) in listOf(5, 12, 18, 24, 30, 36, 42, 48, 54, 60, 66, 72)
            if (isBoss) {
                val bx = sx
                val by = sy - r - px * 5.5f
                val br = px * 4.6f
                // ободок
                paint.color = C_BLACK
                c.drawCircle(bx, by, br + px * 1.1f, paint)
                paint.color = if (open) 0xFFFFC107.toInt() else 0xFF666666.toInt()
                c.drawCircle(bx, by, br, paint)
                // тёмное поле внутри
                paint.color = if (open) 0xDD2A0E00.toInt() else 0xDD222222.toInt()
                c.drawCircle(bx, by, br - px * 0.9f, paint)
                // иконка босса мира
                val bossIcon = when ((i + 1)) {
                    5 -> "bear"; 12 -> "snowman"; 18 -> "scorpion"; 24 -> "spider"
                    30 -> "golem"; 36 -> "mole"; 42 -> "mosquito"; 48 -> "pike"
                    54 -> "crab"; 60 -> "wolf"; 66 -> "excavator"; else -> "leopard"
                }
                val ic = if (open) 0xFFFFE082.toInt() else 0xFFAAAAAA.toInt()
                paint.color = ic
                when (bossIcon) {
                    "bear" -> {
                        c.drawCircle(bx, by, br * 0.42f, paint)
                        c.drawCircle(bx - br * 0.40f, by - br * 0.44f, br * 0.24f, paint)
                        c.drawCircle(bx + br * 0.40f, by - br * 0.44f, br * 0.24f, paint)
                    }
                    "snowman" -> {
                        c.drawCircle(bx, by + br * 0.28f, br * 0.34f, paint)
                        c.drawCircle(bx, by - br * 0.24f, br * 0.25f, paint)
                    }
                    "scorpion" -> {
                        c.drawRect(bx - br * 0.45f, by - br * 0.10f, bx + br * 0.30f, by + br * 0.12f, paint)
                        c.drawRect(bx + br * 0.20f, by - br * 0.45f, bx + br * 0.34f, by + br * 0.10f, paint)
                        c.drawRect(bx - br * 0.55f, by - br * 0.30f, bx - br * 0.42f, by + br * 0.30f, paint)
                    }
                    "spider" -> {
                        c.drawCircle(bx, by, br * 0.30f, paint)
                        for (k in 0 until 4) {
                            val a2 = 0.5f + k * 0.6f
                            c.drawRect(bx - br * 0.55f, by + (k - 1.5f) * br * 0.18f, bx + br * 0.55f, by + (k - 1.5f) * br * 0.18f + px * 0.7f, paint)
                        }
                    }
                    "golem" -> {
                        c.drawRect(bx - br * 0.40f, by - br * 0.40f, bx + br * 0.40f, by + br * 0.40f, paint)
                        c.drawRect(bx - br * 0.55f, by - br * 0.10f, bx - br * 0.35f, by + br * 0.30f, paint)
                        c.drawRect(bx + br * 0.35f, by - br * 0.10f, bx + br * 0.55f, by + br * 0.30f, paint)
                    }
                    "mole" -> {
                        c.drawCircle(bx, by, br * 0.42f, paint)
                        c.drawRect(bx + br * 0.10f, by - br * 0.12f, bx + br * 0.70f, by + br * 0.10f, paint)
                    }
                    "mosquito" -> {
                        c.drawCircle(bx, by + br * 0.15f, br * 0.22f, paint)
                        c.drawRect(bx - br * 0.70f, by - br * 0.55f, bx - br * 0.05f, by - br * 0.35f, paint)
                        c.drawRect(bx + br * 0.05f, by - br * 0.55f, bx + br * 0.70f, by - br * 0.35f, paint)
                    }
                    "pike" -> {
                        c.drawRect(bx - br * 0.50f, by - br * 0.18f, bx + br * 0.30f, by + br * 0.18f, paint)
                        c.drawRect(bx + br * 0.30f, by - br * 0.42f, bx + br * 0.60f, by + br * 0.42f, paint)
                    }
                    "crab" -> {
                        c.drawCircle(bx, by, br * 0.32f, paint)
                        c.drawCircle(bx - br * 0.55f, by - br * 0.22f, br * 0.22f, paint)
                        c.drawCircle(bx + br * 0.55f, by - br * 0.22f, br * 0.22f, paint)
                    }
                    "wolf" -> {
                        c.drawRect(bx - br * 0.42f, by - br * 0.15f, bx + br * 0.36f, by + br * 0.30f, paint)
                        c.drawRect(bx - br * 0.42f, by - br * 0.55f, bx - br * 0.16f, by - br * 0.15f, paint)
                        c.drawRect(bx + br * 0.10f, by - br * 0.55f, bx + br * 0.36f, by - br * 0.15f, paint)
                    }
                    "excavator" -> {
                        c.drawRect(bx - br * 0.45f, by - br * 0.05f, bx + br * 0.15f, by + br * 0.35f, paint)
                        c.drawRect(bx + br * 0.05f, by - br * 0.50f, bx + br * 0.20f, by + br * 0.05f, paint)
                        c.drawRect(bx + br * 0.10f, by - br * 0.60f, bx + br * 0.50f, by - br * 0.42f, paint)
                    }
                    else -> {
                        // барс: голова с ушами
                        c.drawCircle(bx, by, br * 0.42f, paint)
                        c.drawCircle(bx - br * 0.34f, by - br * 0.38f, br * 0.18f, paint)
                        c.drawCircle(bx + br * 0.34f, by - br * 0.38f, br * 0.18f, paint)
                    }
                }
            }
        }
        paint.textAlign = Paint.Align.CENTER

        // шапка
        // шапка с плавным затемнением книзу, чтобы не резала фон
        val hdr = android.graphics.LinearGradient(
            0f, 0f, 0f, h * 0.20f,
            intArrayOf(0xE6000000.toInt(), 0xCC000000.toInt(), 0x00000000),
            floatArrayOf(0f, 0.55f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        paint.shader = hdr
        c.drawRect(0f, 0f, w, h * 0.20f, paint)
        paint.shader = null
        paint.textSize = px * 7f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = px * 1.5f
        paint.color = C_BLACK
        val names = arrayOf("ЛЕТО", "ЗИМА", "ПУСТЫНЯ", "ПЕЩЕРА", "ВУЛКАН", "ШАХТА", "БОЛОТО", "РЕКА", "ПЛЯЖ", "ТЁМНЫЙ ЛЕС", "СТРОЙКА")
        // ── чёрные плашки с белым текстом, как счётчик в уровнях ──
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER

        val lvlTxt = "уровень $level из $totalLevels"
        paint.textSize = px * 6.5f
        val lvlW = paint.measureText(lvlTxt) + px * 9f
        val lvlH = px * 11f
        val lvlX = w / 2f - lvlW / 2f
        val lvlY = h * 0.048f - px * 7.5f
        paint.color = C_BLACK
        c.drawRect(lvlX, lvlY, lvlX + lvlW, lvlY + lvlH, paint)
        paint.color = Color.WHITE
        c.drawText(lvlTxt, w / 2f, h * 0.048f, paint)

        val cntTxt = "монет $coinsGot    слитков $ingotsGot/3"
        paint.textSize = px * 4.6f
        paint.textAlign = Paint.Align.RIGHT
        val cntW = paint.measureText(cntTxt) + px * 8f
        val cntH = px * 9f
        paint.color = C_BLACK
        c.drawRect(w - px * 3f - cntW, h * 0.048f - px * 6f, w - px * 3f, h * 0.048f - px * 6f + cntH, paint)
        paint.textAlign = Paint.Align.RIGHT
        paint.color = cGold
        c.drawText(cntTxt, w - px * 7f, h * 0.048f, paint)
        paint.textAlign = Paint.Align.CENTER

        // подсказка в такой же плашке
        val hintTxt = "проведите по карте пальцем   •   закрытые открываются по порядку"
        paint.textSize = px * 3.6f
        val hintW = paint.measureText(hintTxt) + px * 7f
        paint.color = C_BLACK
        c.drawRect(w / 2f - hintW / 2f, h * 0.955f, w / 2f + hintW / 2f, h * 0.955f + px * 7.5f, paint)
        paint.color = 0xFFFFFFFF.toInt()
        c.drawText(hintTxt, w / 2f, h * 0.985f, paint)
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
        const val KIND_FROG = 17       // болотная лягушка: плюёт
        const val KIND_LEECH = 18      // пиявка: тянется из воды
        const val KIND_SEAL = 32         // тюлень: скользит по льду
        const val KIND_ICEBUG = 33       // ледяной жук: ползёт, стреляет осколками
        const val KIND_SNOWOWL = 34      // белая сова: летит и пикирует
        const val KIND_WELDER = 29       // робот-сварщик: бьёт искрами
        const val KIND_DRONE = 30        // дрон: летает, сбрасывает груз
        const val KIND_BARREL = 31       // бочка: катится, крепкая
        const val KIND_WOLF_SMALL = 26   // волк: срывается с места и бежит
        const val KIND_BOAR = 27         // кабан: разгоняется, не сворачивает
        const val KIND_OWL = 28          // филин: летит и падает сверху
        const val KIND_JELLY = 23       // медуза: плавает, жжёт
        const val KIND_URCHIN = 24      // морской ёж: колючий, крепкий
        const val KIND_GULL = 25        // чайка: пикирует сверху
        const val KIND_FISH = 20       // рыба: выпрыгивает из воды
        const val KIND_HEDGEHOG = 21   // ёж: катится клубком
        const val KIND_PIKE_SMALL = 22 // щучка: выпрыгивает и кусает
        const val KIND_MOSQUITO = 19   // комар: летает и жалит
        const val KIND_WHITERAT = 15   // белая крыса: светящиеся глаза, быстрая
        const val KIND_GASBLOW = 16    // газовый пузырь: лопается и травит
        const val KIND_FIREBUG = 12     // огненный жук: ползёт, оставляет искры
        const val KIND_LAVASLIME = 13   // лавовый слизень: крепкий, стреляет каплями
        const val KIND_SPARK = 14       // летящая искра: мечется под сводом
        const val KIND_ANT = 10       // муравей: ползёт по земле, умирает с одного удара
        const val KIND_BAT = 11       // летучая мышь: летает под потолком пещеры
        const val KIND_ARCHER = 1
        const val KIND_SLIME = 2
        const val KIND_FLYER = 3
        const val KIND_ROLLER = 4
    }
}
