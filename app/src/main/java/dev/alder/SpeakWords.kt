package dev.alder

import java.util.Calendar
import kotlin.random.Random

internal enum class Moment { MORNING, AFTERNOON, EVENING, NIGHT, WEEKEND }

/** What the time says about the viewer: the part of the day, and the weekend, which starts on Friday evening. */
internal fun momentsAt(weekday: Int, hour: Int): List<Moment> {
    val part = when (hour) { in 5..11 -> Moment.MORNING; in 12..16 -> Moment.AFTERNOON; in 17..21 -> Moment.EVENING; else -> Moment.NIGHT }
    val weekend = when (weekday) {
        Calendar.FRIDAY -> hour >= 17
        Calendar.SATURDAY -> true
        Calendar.SUNDAY -> hour < 17
        else -> false
    }
    return listOfNotNull(part, Moment.WEEKEND.takeIf { weekend && part != Moment.NIGHT })
}

/** [count] of [pool] in a random order, those shown longest ago or never first. [shown] has the latest last. */
internal fun freshLines(pool: List<String>, count: Int, shown: List<String>, random: Random): List<String> =
    pool.distinct().shuffled(random).sortedBy { shown.lastIndexOf(it) }.take(count)

/** The question on the Speak screen: half the time one for this moment, so it never says the same as last time. */
internal fun speakPrompt(anytime: List<String>, now: List<String>, shown: List<String>, random: Random): String {
    val pool = if (now.isNotEmpty() && random.nextBoolean()) now else anytime
    return freshLines(pool, 1, shown, random).firstOrNull { it != shown.lastOrNull { s -> s in anytime || s in now } }
        ?: freshLines(anytime + now, 1, shown, random).first()
}

/** Three things to say. The first is about a title the viewer [watched] lately, when there is one ([like] has its place). */
internal fun speakExamples(general: List<String>, like: List<String>, watched: List<String>, shown: List<String>, random: Random): List<String> {
    val title = watched.shuffled(random).minByOrNull { name -> shown.indexOfLast { name in it } }
    val own = title?.let { like.random(random).format(it) }
    return listOfNotNull(own) + freshLines(general, if (own == null) 3 else 2, shown, random)
}
