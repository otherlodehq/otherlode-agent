package com.example.target.kotlinc

class Switches {
    fun enumWithElse(color: Color): Int =
        when (color) {
            Color.RED -> 1
            Color.BLUE -> 3
            else -> 0
        }

    fun enumExhaustive(color: Color): Int =
        when (color) {
            Color.RED -> 1
            Color.GREEN -> 2
            Color.BLUE -> 3
        }

    fun enumProperty(holder: ColorHolder): Int =
        when (holder.color) {
            Color.RED -> 1
            Color.GREEN -> 2
            Color.BLUE -> 3
        }

    fun enumSubjectVal(holder: ColorHolder): Int =
        when (val color = holder.color) {
            Color.RED -> 1
            Color.GREEN -> color.ordinal
            Color.BLUE -> 3
        }

    fun enumSubjectValWithElse(holder: ColorHolder): Int =
        when (val color = holder.color) {
            Color.RED -> 1
            Color.BLUE -> color.ordinal
            else -> 0
        }

    fun enumNullable(color: Color?): Int =
        when (color) {
            Color.RED -> 1
            Color.GREEN -> 2
            Color.BLUE -> 3
            null -> 4
        }

    fun sealedWhen(shape: Shape): Int =
        when (shape) {
            is Shape.Circle -> shape.radius
            is Shape.Square -> 2
            Shape.Point -> 3
        }

    fun sealedSubjectVal(holder: ShapeHolder): Int =
        when (val shape = holder.shape) {
            is Shape.Circle -> shape.radius
            is Shape.Square -> 2
            Shape.Point -> 3
        }

    fun booleanWhen(on: Boolean): Int =
        when (on) {
            true -> 1
            false -> 2
        }

    suspend fun suspendBooleanWhen(on: suspend () -> Boolean): Int =
        when (on()) {
            true -> 1
            false -> 2
        }

    fun nullableBooleanWhen(on: Boolean?): Int =
        when (on) {
            true -> 1
            false -> 2
            null -> 3
        }

    fun enumInInlinedDefault(color: Color): Int = withEnumDefault(color) { it + 1 }

    fun enumNameInInlinedDefault(color: Color): String = withNameDefault(color) { it + "!" }

    fun sealedInInlinedDefault(shape: Shape): Int = withSealedDefault(shape) { it + 1 }

    fun stringWhen(status: String): Int =
        when (status) {
            "open" -> 1
            "closed", "done" -> 2
            "Aa" -> 3
            "BB" -> 4
            else -> 0
        }
}

class ColorHolder(
    val color: Color,
)

sealed interface Shape {
    class Circle(
        val radius: Int,
    ) : Shape

    class Square : Shape

    object Point : Shape
}

class ShapeHolder(
    val shape: Shape,
)

inline fun withEnumDefault(
    color: Color,
    n: Int =
        when (color) {
            Color.RED -> 1
            Color.GREEN -> 2
            Color.BLUE -> 3
        },
    use: (Int) -> Int,
): Int = use(n)

inline fun withNameDefault(
    color: Color,
    name: String =
        when (color) {
            Color.RED -> "r"
            Color.GREEN -> "g"
            Color.BLUE -> "b"
        },
    use: (String) -> String,
): String = use(name)

inline fun withSealedDefault(
    shape: Shape,
    n: Int =
        when (shape) {
            is Shape.Circle -> 1
            is Shape.Square -> 2
            Shape.Point -> 3
        },
    use: (Int) -> Int,
): Int = use(n)
