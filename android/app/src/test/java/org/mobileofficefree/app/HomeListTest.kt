package org.mobileofficefree.app

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeListTest {
    private val istanbul = TimeZone.getTimeZone("Europe/Istanbul")
    private val full = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT).apply { timeZone = istanbul }

    private fun at(text: String) = full.parse(text)!!.time

    private fun dates(now: String) = FileDates(
        marks = DayMarks.at(at(now), istanbul),
        date = SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).apply { timeZone = istanbul },
        time = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = istanbul },
        today = { "Bugün $it" },
        yesterday = { "Dün $it" },
    )

    @Test
    fun recentDaysAreNamedAndOthersDated() {
        val d = dates("01.01.2027 09:30")
        assertEquals("Bugün 09:05", d.label(at("01.01.2027 09:05")))
        assertEquals("Bugün 00:00", d.label(at("01.01.2027 00:00")))
        assertEquals("Dün 23:59", d.label(at("31.12.2026 23:59")))
        assertEquals("Dün 00:00", d.label(at("31.12.2026 00:00")))
        assertEquals("30.12.2026", d.label(at("30.12.2026 23:59")))
        // A clock set wrong (tomorrow), and a provider that does not say.
        assertEquals("02.01.2027", d.label(at("02.01.2027 00:00")))
        assertEquals("", d.label(0))
    }

    @Test
    fun aDayWithAClockChangeIsStillOneDay() {
        val berlin = TimeZone.getTimeZone("Europe/Berlin")
        val f = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT).apply { timeZone = berlin }
        val marks = DayMarks.at(f.parse("29.03.2027 12:00")!!.time, berlin)
        assertEquals("28.03.2027 00:00", f.format(marks.yesterday))
        assertEquals("29.03.2027 00:00", f.format(marks.today))
        assertEquals("30.03.2027 00:00", f.format(marks.tomorrow))
    }

    @Test
    fun foldersAreNamedAsPeopleKnowThem() {
        val root = "/storage/emulated/0"
        assertEquals("WhatsApp Documents", folderName("$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/a.pdf", root))
        assertEquals("Download", folderName("$root/Download/a.pdf", root))
        assertNull(folderName("$root/a.pdf", root))
        assertNull(folderName("/storage/1A2B-3C4D/a.pdf", root))
        assertEquals("İşler", folderName("/storage/1A2B-3C4D/İşler/a.pdf", root))
        assertNull(folderName(null, root))
        assertNull(folderName("/a.pdf", ""))
        assertEquals("Belgeler", folderName("/Belgeler/a.pdf", ""))
    }

    @Test
    fun longListsOfNamesAreCut() {
        assertEquals("• a\n• b", bulletList(listOf("a", "b")))
        val many = bulletList((1..5000).map { "$it" }).lines()
        assertEquals(NAMES_SHOWN + 1, many.size)
        assertEquals("…", many.last())
    }
}
