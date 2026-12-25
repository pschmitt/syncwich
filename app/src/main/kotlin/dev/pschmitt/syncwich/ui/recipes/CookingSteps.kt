package dev.pschmitt.syncwich.ui.recipes

private val DURATION =
    Regex(
        """(\d+)(?:\s*(?:-|–|to|bis)\s*\d+)?\s*""" +
            """(hours?|hrs?|h|stunden?|std|minutes?|mins?|minuten?|seconds?|secs?|sekunden?|sek)""" +
            """(?!\p{L})(?:\.?\s*(?:and|und)?\s*(\d+)\s*(?:minutes?|mins?|minuten?)(?!\p{L}))?""",
        RegexOption.IGNORE_CASE,
    )

/**
 * The first duration a step names, for its timer. "10 to 12 minutes" gives 10, because looking at
 * the food too early does no harm.
 */
fun stepDurationSeconds(text: String): Int? {
    val match = DURATION.find(text) ?: return null
    val (amount, unit, extraMinutes) = match.destructured
    val value = amount.toLongOrNull() ?: return null
    val seconds =
        when (unit.lowercase().first()) {
            'h' -> value * 3600
            'm' -> value * 60
            else -> if (unit.lowercase().startsWith("st")) value * 3600 else value
        } + (extraMinutes.toLongOrNull() ?: 0L) * 60
    return seconds.takeIf { it in 1..MAX_TIMER_SECONDS }?.toInt()
}

private const val MAX_TIMER_SECONDS = 24 * 60 * 60L

/** "10:00", or "1:30:00" from an hour on. */
fun formatTimer(seconds: Int): String {
    val left = seconds.coerceAtLeast(0)
    val hours = left / 3600
    val minutes = left % 3600 / 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, left % 60)
    else "%d:%02d".format(minutes, left % 60)
}

/** Where to go on cooking: the first step that is not done, or the start of a finished recipe. */
fun firstOpenStep(stepCount: Int, completed: Set<Int>): Int =
    (0 until stepCount).firstOrNull { it !in completed } ?: 0
