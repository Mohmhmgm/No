package com.chess.lan

/** Vector piece shapes on a 100x100 grid (polygons, circles, detail lines). */
class VP(val polys: List<FloatArray>, val circs: List<FloatArray>, val lines: List<FloatArray>)

val VPIECES: Map<Char, VP> = mapOf(
    'p' to VP(listOf(floatArrayOf(22f, 90f, 78f, 90f, 76f, 81f, 24f, 81f), floatArrayOf(39f, 46f, 61f, 46f, 65f, 62f, 73f, 81f, 27f, 81f, 35f, 62f)), listOf(floatArrayOf(50f, 31f, 14f)), listOf()),
    'r' to VP(listOf(floatArrayOf(22f, 90f, 78f, 90f, 76f, 81f, 24f, 81f), floatArrayOf(27f, 18f, 38f, 18f, 38f, 25f, 44f, 25f, 44f, 18f, 56f, 18f, 56f, 25f, 62f, 25f, 62f, 18f, 73f, 18f, 73f, 38f, 66f, 45f, 66f, 66f, 75f, 81f, 25f, 81f, 34f, 66f, 34f, 45f, 27f, 38f)), listOf(), listOf(floatArrayOf(34f, 38f, 66f, 38f))),
    'b' to VP(listOf(floatArrayOf(22f, 90f, 78f, 90f, 76f, 81f, 24f, 81f), floatArrayOf(50f, 20f, 62f, 33f, 63f, 45f, 55f, 55f, 60f, 63f, 60f, 70f, 71f, 81f, 29f, 81f, 40f, 70f, 40f, 63f, 45f, 55f, 37f, 45f, 38f, 33f)), listOf(floatArrayOf(50f, 15f, 6f)), listOf(floatArrayOf(44f, 38f, 56f, 48f))),
    'n' to VP(listOf(floatArrayOf(22f, 90f, 78f, 90f, 76f, 81f, 24f, 81f), floatArrayOf(28f, 81f, 33f, 62f, 42f, 48f, 37f, 42f, 28f, 47f, 21f, 44f, 20f, 40f, 33f, 26f, 38f, 16f, 45f, 10f, 48f, 20f, 60f, 22f, 72f, 36f, 76f, 58f, 72f, 81f)), listOf(), listOf()),
    'q' to VP(listOf(floatArrayOf(22f, 90f, 78f, 90f, 76f, 81f, 24f, 81f), floatArrayOf(22f, 28f, 33f, 56f, 38f, 26f, 50f, 54f, 62f, 26f, 67f, 56f, 78f, 28f, 72f, 74f, 76f, 81f, 24f, 81f, 28f, 74f)), listOf(floatArrayOf(22f, 24f, 5f), floatArrayOf(38f, 20f, 5f), floatArrayOf(50f, 17f, 5f), floatArrayOf(62f, 20f, 5f), floatArrayOf(78f, 24f, 5f)), listOf()),
    'k' to VP(listOf(floatArrayOf(22f, 90f, 78f, 90f, 76f, 81f, 24f, 81f), floatArrayOf(46f, 6f, 54f, 6f, 54f, 13f, 61f, 13f, 61f, 20f, 54f, 20f, 54f, 27f, 46f, 27f, 46f, 20f, 39f, 20f, 39f, 13f, 46f, 13f), floatArrayOf(30f, 36f, 70f, 36f, 76f, 50f, 66f, 62f, 72f, 81f, 28f, 81f, 34f, 62f, 24f, 50f)), listOf(), listOf(floatArrayOf(50f, 36f, 50f, 60f)))
)
