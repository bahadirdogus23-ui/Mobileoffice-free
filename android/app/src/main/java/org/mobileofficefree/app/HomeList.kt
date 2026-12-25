package org.mobileofficefree.app

import java.util.Calendar
import java.util.Date
import java.util.TimeZone

/** The start of today and of yesterday (milliseconds), for the home list's dates; made again whenever the list comes back on screen. */
internal class DayMarks(val yesterday: Long, val today: Long, val tomorrow: Long) {
    companion object {
        fun at(now: Long, zone: TimeZone = TimeZone.getDefault()): DayMarks {
            val day = Calendar.getInstance(zone).apply {
                timeInMillis = now
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            fun moved(days: Int) = (day.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, days) }.timeInMillis
            return DayMarks(moved(-1), day.timeInMillis, moved(1))
        }
    }
}

/**
 * When a file was changed or opened, as people say it: "Today 14:05", "Yesterday 09:12", else the
 * date. [today] and [yesterday] put the time into the words for them ("Bugün %s").
 */
internal class FileDates(
    private val marks: DayMarks,
    private val date: java.text.DateFormat,
    private val time: java.text.DateFormat,
    private val today: (String) -> String,
    private val yesterday: (String) -> String,
) {
    fun label(at: Long): String = when {
        // A provider that does not say (0), or a file from a clock set wrong, gets no made-up day.
        at <= 0L -> ""
        at in marks.today until marks.tomorrow -> today(time.format(Date(at)))
        at in marks.yesterday until marks.today -> yesterday(time.format(Date(at)))
        else -> date.format(Date(at))
    }
}

/**
 * The folder [path] lies in, as the person knows it: its own name, or null at the top of the
 * storage [root]. Documents of the same name in different folders are told apart by it.
 */
internal fun folderName(path: String?, root: String): String? {
    val parent = path?.substringBeforeLast('/', "")?.trimEnd('/').orEmpty()
    if (parent.isEmpty() || parent == root.trimEnd('/') || CARD_ROOT.matches(parent)) return null
    return parent.substringAfterLast('/').ifEmpty { null }
}

/** The top of a memory card: a volume's number, not a folder's name. */
private val CARD_ROOT = Regex("/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")
