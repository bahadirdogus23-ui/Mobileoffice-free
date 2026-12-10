package org.mobileofficefree.app

import java.io.File
import java.io.IOException

internal data class MeasurementRecord(val kind: String, val name: String, val values: List<Long>)

/** A damaged record must not prevent later records from being loaded. Accept legacy durations. */
internal fun parseMeasurementRecord(line: String): MeasurementRecord? {
    val parts = line.split('\t')
    if (parts.size < 2 || parts[1].isBlank()) return null
    if (!((parts[0] == "S" && parts.size in 7..8) || (parts[0] == "J" && parts.size == 6))) return null
    val values = parts.drop(2).map { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    return MeasurementRecord(parts[0], parts[1], values)
}

/** Replace only a complete snapshot; report failures so the caller can retry. */
internal fun writeMeasurementSnapshot(file: File, text: String) {
    val temporary = File(file.parentFile, "${file.name}.tmp")
    temporary.writeText(text)
    if (!temporary.renameTo(file)) throw IOException("Cannot replace measurement snapshot")
}

/** The home screen's name in the measurements (AppRoot sets it while no document is open). */
internal const val HOME_SCREEN = "Ana ekran"

/**
 * Where a stutter or an event happened, for the report: the screen, and on the home screen also
 * what it was doing ([homeState]: reading the file list, settings open…; [indexing]: preparing
 * the search index in the background), else "boşta" (idle).
 */
internal fun screenWhere(screen: String, homeState: String?, indexing: Boolean): String {
    if (screen != HOME_SCREEN) return screen
    val parts = listOfNotNull(homeState, if (indexing) "arama dizini hazırlanıyor" else null)
    return "$screen · " + parts.ifEmpty { listOf("boşta") }.joinToString(" · ")
}

/**
 * Frame gaps longer than this are the app asleep in the background (or the phone's screen off),
 * not a stutter: they are not kept as events.
 */
internal const val ASLEEP_GAP_MS = 5_000L

/**
 * Whether a gap of [gapMs] between two frames is kept as a stutter event: over [longMs], and not
 * the app asleep ([ASLEEP_GAP_MS]). The gap after the process's very first frame is not one of
 * these at all: it is that frame being drawn (the first composition of the whole screen), and is
 * kept as its own duration instead.
 */
internal fun isStutterEvent(gapMs: Long, longMs: Long): Boolean = gapMs in (longMs + 1)..ASLEEP_GAP_MS
