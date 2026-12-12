package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The change log in version.json ("changes") and what the update sheet lists from it. */
class UpdateChangesTest {
    private val manifest = """
        {"versionCode": 300, "versionName": "0.1.0-dev.300", "builtAt": "2026-12-12T21:00:00Z",
         "notes": {"tr": "• eski"},
         "changes": [
           {"at": "2026-12-01", "tr": "Eski özellik", "en": "Old feature", "kind": "yeni"},
           {"at": "2026-12-12T20:38:50Z", "tr": "  İki parmakla\n kaydırma  düzeltildi ", "en": "Two-finger pan fixed", "kind": "düzeltme"},
           {"at": "2026-12-10T21:00:00+03:00", "tr": "Ayarlar hızlı açılıyor", "kind": "iyilestirme"},
           {"at": "2026-12-11T10:00:00Z", "en": "Only English", "kind": "garip"},
           {"at": "dün", "tr": "Tarihi bozuk"},
           {"at": "2026-12-05T10:00:00", "tr": "Saat dilimi yok"},
           {"at": "2026-12-06T10:00:00Z", "kind": "yeni"},
           {"tr": "Tarihsiz"},
           "not an object",
           {"at": 12345, "tr": "Sayı tarih"}
         ],
         "apks": []}
    """.trimIndent()

    private fun at(text: String): Long = UpdateCore.parseTime(text)!!

    @Test
    fun readsChangesNewestFirstAndLeavesOutBadEntries() {
        val changes = UpdateCore.parse(manifest).changes
        assertEquals(4, changes.size)
        assertEquals(listOf("İki parmakla kaydırma düzeltildi", null, "Ayarlar hızlı açılıyor", "Eski özellik"), changes.map { it.tr })
        assertEquals(listOf(UpdateChange.KIND_FIXED, null, UpdateChange.KIND_IMPROVED, UpdateChange.KIND_NEW), changes.map { it.kind })
        assertEquals(at("2026-12-10T18:00:00Z"), changes[2].at)
        // A date alone counts as the end of that day (UTC).
        assertEquals(at("2026-12-01T23:59:59Z"), changes[3].at)
    }

    @Test
    fun missingOrBrokenChangesGiveNone() {
        val old = """{"versionCode": 2, "versionName": "x", "apks": []}"""
        assertTrue(UpdateCore.parse(old).changes.isEmpty())
        assertTrue(UpdateCore.parseChanges("not a list").isEmpty())
        assertTrue(UpdateCore.parseChanges(listOf<Any?>()).isEmpty())
        assertTrue(UpdateCore.parseChanges(null).isEmpty())
    }

    @Test
    fun parsesTimes() {
        assertEquals(at("2026-12-11T22:00:00Z"), UpdateCore.parseTime("2026-12-12T01:00:00+03:00"))
        assertEquals(at("2026-12-12T23:59:59Z"), UpdateCore.parseTime("2026-12-12"))
        for (bad in listOf(null, "", "  ", "2026-13-01", "2026-12-12T10:00:00", "yarın", "x".repeat(100))) {
            assertNull(bad, UpdateCore.parseTime(bad))
        }
    }

    @Test
    fun capsLongTextsAndManyEntries() {
        val many = (0 until 500).map { mapOf("at" to "2026-01-01T00:00:00Z", "tr" to "ş".repeat(1000)) }
        val changes = UpdateCore.parseChanges(many)
        assertEquals(UpdateCore.MAX_CHANGES, changes.size)
        assertTrue(changes.all { val t = it.tr.orEmpty(); t.length == UpdateCore.MAX_CHANGE_TEXT && t.endsWith("…") })
    }

    @Test
    fun listsWhatIsNewerThanTheRunningBuild() {
        val changes = UpdateCore.parse(manifest).changes
        // Built on the 10th at 20:00 UTC: the entries of the 11th and 12th are new.
        val since = UpdateCore.changesSince(changes, at("2026-12-10T20:00:00Z"))
        assertTrue(since.sinceInstalled)
        assertEquals(listOf("Two-finger pan fixed", "Only English"), since.changes.map { it.en })
        // An entry exactly at the build time is already in it.
        assertEquals(1, UpdateCore.changesSince(changes, at("2026-12-11T10:00:00Z")).changes.size)
    }

    @Test
    fun fallsBackToTheNewestWhenNothingIsNewerOrTheTimeIsUnknown() {
        val changes = (1..9).map { UpdateChange(it * 1000L, "t$it", null, null) }
        val none = UpdateCore.changesSince(changes, 1_000_000L)
        assertFalse(none.sinceInstalled)
        assertEquals(listOf("t9", "t8", "t7", "t6", "t5"), none.changes.map { it.tr })
        val unknown = UpdateCore.changesSince(changes, 0L)
        assertFalse(unknown.sinceInstalled)
        assertEquals(UpdateCore.FALLBACK_CHANGES, unknown.changes.size)
        val empty = UpdateCore.changesSince(emptyList(), 0L)
        assertTrue(empty.changes.isEmpty())
    }

    @Test
    fun picksThePersonsLanguageWithFallback() {
        val changes = UpdateCore.parse(manifest).changes
        assertEquals(
            listOf("İki parmakla kaydırma düzeltildi", "Only English", "Ayarlar hızlı açılıyor", "Eski özellik"),
            UpdateCore.lines(changes, "tr").map { it.text },
        )
        assertEquals(
            listOf("Two-finger pan fixed", "Only English", "Ayarlar hızlı açılıyor", "Old feature"),
            UpdateCore.lines(changes, "de").map { it.text },
        )
        assertEquals("Eski özellik", changes.last().text("TR"))
        assertEquals("Old feature", changes.last().text("en"))
    }

    @Test
    fun groupsByKindInAFixedOrder() {
        val lines = listOf(
            ChangeLine(UpdateChange.KIND_FIXED, "f1"),
            ChangeLine(null, "o1"),
            ChangeLine(UpdateChange.KIND_NEW, "n1"),
            ChangeLine(UpdateChange.KIND_FIXED, "f2"),
            ChangeLine(UpdateChange.KIND_IMPROVED, "i1"),
        )
        assertEquals(
            listOf(UpdateChange.KIND_NEW to listOf("n1"), UpdateChange.KIND_IMPROVED to listOf("i1"), UpdateChange.KIND_FIXED to listOf("f1", "f2"), null to listOf("o1")),
            UpdateCore.groupByKind(lines),
        )
        assertEquals(listOf(null to listOf("a", "b")), UpdateCore.groupByKind(listOf(ChangeLine(null, "a"), ChangeLine(null, "b"))))
        assertTrue(UpdateCore.groupByKind(emptyList()).isEmpty())
    }

    @Test
    fun kindsWithAndWithoutTurkishLetters() {
        assertEquals(UpdateChange.KIND_FIXED, UpdateCore.changeKind("Düzeltme"))
        assertEquals(UpdateChange.KIND_FIXED, UpdateCore.changeKind("duzeltme"))
        assertEquals(UpdateChange.KIND_IMPROVED, UpdateCore.changeKind(" iyileştirme "))
        assertEquals(UpdateChange.KIND_NEW, UpdateCore.changeKind("new"))
        assertNull(UpdateCore.changeKind("başka"))
        assertNull(UpdateCore.changeKind(null))
    }

    @Test
    fun keptListSurvivesEncodingWithTurkishAndQuotes() {
        val changes = listOf(
            UpdateChange(at("2026-12-12T20:38:50Z"), "\"Klasörünü aç\" — ğüşıöç İ\\ \u0001", "Open \"folder\"", UpdateChange.KIND_NEW),
            UpdateChange(at("2026-12-01T00:00:00Z"), null, "Only English", null),
        )
        val decoded = UpdateCore.decodeChanges(UpdateCore.encodeChanges(changes))
        assertEquals(2, decoded.size)
        assertEquals(changes[1], decoded[1])
        assertEquals(changes[0].at, decoded[0].at)
        assertEquals(changes[0].en, decoded[0].en)
        assertEquals(changes[0].kind, decoded[0].kind)
        // The control character becomes a space and is then trimmed like any whitespace.
        assertEquals("\"Klasörünü aç\" — ğüşıöç İ\\", decoded[0].tr)
        assertTrue(UpdateCore.decodeChanges(null).isEmpty())
        assertTrue(UpdateCore.decodeChanges("{bozuk").isEmpty())
        assertTrue(UpdateCore.decodeChanges("[]").isEmpty())
    }
}
