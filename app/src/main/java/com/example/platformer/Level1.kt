package com.example.platformer

/**
 * Уровень 1-1 «Путь к фонарю».
 * Все координаты — в тайлах (1 тайл = 48 px). y растёт вниз.
 */
object Level1 {

    const val TILE = 48
    const val W = 60      // ширина уровня в тайлах
    const val H = 20      // высота уровня в тайлах

    /** Прямоугольник в тайловых координатах: x, y, ширина, высота. */
    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        val right get() = x + w
        val bottom get() = y + h
    }

    data class Enemy(val x: Int, val y: Int, val fromX: Int, val toX: Int)
    data class Rope(val x: Int, val y: Int, val length: Int)
    data class Mover(val x: Int, val y: Int, val toX: Int, val speed: Float)
    data class Checkpoint(val x: Int, val y: Int)
    data class Chest(val x: Int, val y: Int)
    data class Exit(val x: Int, val y: Int)
    data class Spawn(val x: Int, val y: Int)

    /** Обычная твёрдая земля и платформы. */
    val solids = listOf(
        // Стартовая площадка
        Rect(0, 16, 14, 4),
        // Парящие платформы над первой ямой
        Rect(14, 12, 3, 1),
        Rect(17, 9, 3, 1),
        // Площадка после первой ямы
        Rect(20, 13, 3, 1),
        // Земля после шипов
        Rect(23, 16, 6, 4),
        // Ступени вверх
        Rect(24, 13, 2, 1),
        Rect(26, 11, 2, 1),
        Rect(28, 9, 5, 1),
        // Верхняя полка с чекпоинтом
        Rect(34, 11, 6, 1),
        // Площадки до и после провала с верёвкой
        Rect(40, 13, 3, 1),
        Rect(48, 13, 4, 1),
        // Вертикальные платформы-«лестница»
        Rect(43, 12, 2, 1),
        Rect(45, 10, 2, 1),
        Rect(47, 8, 2, 1),
        // Финишная площадка
        Rect(52, 16, 8, 4),
        Rect(50, 13, 3, 1)
    )

    /** Шипы — смертельны при касании. */
    val spikes = listOf(
        Rect(15, 15, 2, 1),
        Rect(23, 15, 1, 1),
        Rect(33, 15, 1, 1),
        Rect(41, 15, 3, 1)
    )

    /** Лава — тоже смертельна. */
    val lava = listOf(Rect(45, 17, 5, 3))

    /** Монеты: x, y в тайлах. */
    val coins = listOf(
        // Стартовая дуга
        Triple(4, 13, 0), Triple(5, 12, 0), Triple(6, 12, 0),
        Triple(7, 12, 0), Triple(8, 13, 0), Triple(9, 12, 0),
        // Над парящими платформами
        Triple(14, 10, 0), Triple(18, 7, 0),
        // Дуга над шипами
        Triple(19, 12, 0), Triple(20, 11, 0), Triple(21, 12, 0),
        // На скрипаче
        Triple(23, 14, 0), Triple(24, 14, 0),
        // На верхней полке
        Triple(28, 7, 0), Triple(29, 7, 0), Triple(30, 7, 0),
        // Над провалом с верёвкой
        Triple(36, 9, 0), Triple(38, 9, 0),
        // На лестнице
        Triple(44, 10, 0), Triple(46, 8, 0),
        // Над лавой
        Triple(46, 6, 0), Triple(48, 6, 0),
        // Перед выходом
        Triple(51, 11, 0), Triple(52, 11, 0)
    )

    /** Враги-скрипачи: x, y (точка пола), диапазон патрулирования. */
    val enemies = listOf(
        Enemy(24, 16, 2, 28),
        Enemy(29, 10, 3, 33),
        Enemy(53, 17, 2, 58)
    )

    /** Верёвка (качели): x тайл, верхняя точка, длина. */
    val ropes = listOf(Rope(37, 10, 6))

    /** Движущиеся платформы. */
    val movers = listOf(
        Mover(44, 14, toX = 51, speed = 0.6f),
        Mover(49, 14, toX = 44, speed = 0.6f)
    )

    /** Чекпоинты. */
    val checkpoints = listOf(Checkpoint(34, 11), Checkpoint(52, 16))

    /** Сундук с бонусом. */
    val chests = listOf(Chest(54, 15))

    /** Выход — дверь с фонарём. */
    val exit = Exit(58, 16)

    /** Старт героя. */
    val spawn = Spawn(2, 15)
}
