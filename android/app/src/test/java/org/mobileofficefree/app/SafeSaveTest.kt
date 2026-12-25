package org.mobileofficefree.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SafeSaveTest {
    @get:Rule val folder = TemporaryFolder()

    // --- Same file ------------------------------------------------------------------------

    @Test
    fun storageDocumentIdsPointToPaths() {
        val ext = "com.android.externalstorage.documents"
        assertEquals("/storage/emulated/0/Documents/Rapor.xlsx", documentTarget(ext, "primary:Documents/Rapor.xlsx")?.path)
        assertEquals("/storage/1A2B-3C4D/İş/a.docx", documentTarget(ext, "1A2B-3C4D:İş/a.docx")?.path)
        assertEquals("/storage/emulated/0/Documents/a.txt", documentTarget(ext, "home:a.txt")?.path)
        val downloads = "com.android.providers.downloads.documents"
        assertEquals("/storage/emulated/0/Download/a.pdf", documentTarget(downloads, "raw:/storage/emulated/0/Download/a.pdf")?.path)
        assertEquals(42L, documentTarget(downloads, "msf:42")?.mediaId)
        assertNull(documentTarget(downloads, "17"))
        assertEquals(7L, documentTarget("com.android.providers.media.documents", "document:7")?.mediaId)
        assertNull(documentTarget("com.google.android.apps.docs.storage", "acc=1;doc=encoded=abc"))
    }

    @Test
    fun pathAliasesAndLetterCaseCompareEqual() {
        assertEquals(normalizedPath("/storage/emulated/0/Documents/RAPOR.xlsx"), normalizedPath("/sdcard/Documents/rapor.xlsx"))
        assertEquals(normalizedPath("/storage/emulated/0/a.txt"), normalizedPath("/storage/self/primary/a.txt"))
        // Turkish letters: lower-cased with Locale.ROOT, the same on every phone.
        assertEquals(normalizedPath("/sdcard/İş/Bütçe.txt"), normalizedPath("/storage/emulated/0/İŞ/BÜTÇE.TXT"))
    }

    @Test
    fun homeListAddressAndSaveAsDocumentAreTheSameFile() {
        // The home list's MediaStore record and the storage document "Save as" returns for it.
        val listed = FileIdentity("content://media/external/file/12", setOf(normalizedPath("/storage/emulated/0/Documents/Rapor.xlsx")), setOf(12L), "Rapor.xlsx", 5000)
        val picked = FileIdentity("content://com.android.externalstorage.documents/document/primary%3ADocuments%2FRapor.xlsx", setOf(normalizedPath("/storage/emulated/0/Documents/Rapor.xlsx")), emptySet(), "Rapor.xlsx", 5000)
        assertTrue(sameFileIdentity(listed, picked))
        // Downloads' "msf:" document and the MediaStore record share the id.
        val byId = FileIdentity("content://com.android.providers.downloads.documents/document/msf%3A12", emptySet(), setOf(12L), "Rapor.xlsx", 5000)
        assertTrue(sameFileIdentity(listed, byId))
    }

    @Test
    fun locatedFilesInDifferentPlacesAreDifferent() {
        val a = FileIdentity("file:///storage/emulated/0/A/r.xlsx", setOf("/storage/emulated/0/a/r.xlsx"), name = "r.xlsx", size = 10)
        val b = FileIdentity("content://x/b", setOf("/storage/emulated/0/b/r.xlsx"), name = "r.xlsx", size = 10)
        assertFalse(sameFileIdentity(a, b))
    }

    @Test
    fun unsureErrsOnSameOnlyForSameNameAndSize() {
        val listed = FileIdentity("content://media/external/file/12", setOf("/storage/emulated/0/documents/rapor.xlsx"), setOf(12L), "Rapor.xlsx", 5000)
        // A cloud drive's document: nothing to compare but name and size.
        assertTrue(sameFileIdentity(listed, FileIdentity("content://cloud/doc/1", name = "rapor.XLSX", size = 5000)))
        assertFalse(sameFileIdentity(listed, FileIdentity("content://cloud/doc/1", name = "Rapor.xlsx", size = 4999)))
        // A new, empty file is never the opened one.
        assertFalse(sameFileIdentity(listed.copy(size = 0), FileIdentity("content://cloud/doc/2", name = "Rapor.xlsx", size = 0)))
        assertFalse(sameFileIdentity(listed, FileIdentity("content://cloud/doc/3")))
        assertTrue(sameFileIdentity(FileIdentity("content://x/1"), FileIdentity("content://x/1")))
    }

    // --- Kept originals -------------------------------------------------------------------

    private val day = 24L * 60 * 60 * 1000

    @Test
    fun pruningDropsOldAndExcessButNeverFailedForRoom() {
        val now = 100 * day
        val entries = listOf(
            BackupEntry("old", 10, now - 8 * day, failed = false),
            BackupEntry("failedOld", 10, now - 31 * day, failed = true),
            BackupEntry("failedKept", 900, now - 20 * day, failed = true),
            BackupEntry("new1", 50, now - 1, failed = false),
            BackupEntry("new2", 50, now - 2, failed = false),
            BackupEntry("new3", 50, now - 3, failed = false),
        )
        val pruned = backupsToPrune(entries, now, maxCount = 3, maxBytes = 960)
        // "failedKept" counts against the limits but stays; the oldest recent ones go first.
        assertEquals(setOf("old", "failedOld", "new2", "new3"), pruned)
    }

    @Test
    fun keepsTheOriginalUnderItsName() {
        val store = BackupStore(File(folder.root, "backup"))
        val kept = store.keep("k", "Bütçe 2026.xlsx", 1000) { ByteArrayInputStream("original".toByteArray()) }
        assertNotNull(kept)
        assertEquals("Bütçe 2026.xlsx", kept!!.file.name)
        assertEquals("original", kept.file.readText())
        assertFalse(File(folder.root, "backup/k.tmp").exists())
    }

    @Test
    fun nothingKeptForNewEmptyOrTooLargeFiles() {
        val store = BackupStore(File(folder.root, "backup"), maxOneBytes = 4)
        assertNull(store.keep("new", "a.txt", 1) { null })
        assertNull(store.keep("empty", "a.txt", 1) { ByteArrayInputStream(ByteArray(0)) })
        assertNull(store.keep("large", "a.txt", 1) { ByteArrayInputStream("12345".toByteArray()) })
        assertNull(store.current("large"))
        assertThrows(FileNotFoundException::class.java) { store.keep("missing", "a.txt", 1) { throw FileNotFoundException() } }
        assertFalse(File(folder.root, "backup/missing.tmp").exists())
    }

    @Test
    fun afterAFailedWriteTheWholeOriginalIsNotReplacedByWhatWasLeft() {
        val store = BackupStore(File(folder.root, "backup"))
        store.keep("k", "a.docx", 1) { ByteArrayInputStream("whole original".toByteArray()) }
        store.markFailed("k")
        // The retry finds the file cut short: the original kept before stays.
        val again = store.keep("k", "a.docx", 2) { ByteArrayInputStream("cut".toByteArray()) }
        assertEquals("whole original", again!!.file.readText())
        // A write that worked ends the mark; the next save keeps what is there then.
        store.clearFailed("k")
        assertFalse(store.failed("k"))
        val next = store.keep("k", "a.docx", 3) { ByteArrayInputStream("saved version".toByteArray()) }
        assertEquals("saved version", next!!.file.readText())
    }

    @Test
    fun aLargeOriginalIsKeptOnlyUntilTheWriteWorked() {
        val store = BackupStore(File(folder.root, "backup"), maxStayingBytes = 4)
        fun keep(key: String, content: String) = store.keep(key, "a.pptx", 1) { ByteArrayInputStream(content.toByteArray()) }
        // Kept while its file is written, like any other…
        assertEquals("12345", keep("large", "12345")!!.file.readText())
        store.markWriting("large", "content://x/large")
        store.clearFailed("large")
        // …and gone once that worked: the storage is the person's.
        assertNull(store.current("large"))
        assertFalse(File(folder.root, "backup/large").exists())
        // A small one stays a while.
        keep("small", "1234")
        store.clearFailed("small")
        assertNotNull(store.current("small"))
        // A write that failed keeps the large one too.
        keep("large", "12345")
        store.markWriting("large", "content://x/large")
        store.markFailed("large")
        assertEquals("12345", store.current("large")!!.file.readText())
    }

    @Test
    fun aWriteTheAppDidNotLiveToEndIsToldOnceOnTheNextStart() {
        val store = BackupStore(File(folder.root, "backup"))
        store.keep("k", "Sunum.pptx", 5) { ByteArrayInputStream("whole original".toByteArray()) }
        store.markWriting("k", "content://x/Sunum.pptx")
        // The app ends here. The next one finds what was being written, and the original.
        val next = BackupStore(File(folder.root, "backup"))
        assertTrue(next.failed("k"))
        val (dest, original) = next.takeInterrupted()!!
        assertEquals("content://x/Sunum.pptx", dest)
        assertEquals("Sunum.pptx", original.file.name)
        assertEquals("whole original", original.file.readText())
        assertNull(next.takeInterrupted())
        // What the cut write left behind never replaces it, until a write works.
        assertEquals("whole original", next.keep("k", "Sunum.pptx", 9) { ByteArrayInputStream("cut".toByteArray()) }!!.file.readText())
        next.clearFailed("k")
        assertFalse(next.failed("k"))
        // One that never got to the file (it could not be opened for writing) is no failed write.
        next.markWriting("k", "content://x/Sunum.pptx")
        next.notWritten("k")
        assertFalse(next.failed("k"))
        // A write that ended leaves nothing to tell, and neither does an empty folder.
        next.markWriting("k", "content://x/Sunum.pptx")
        next.clearFailed("k")
        assertNull(next.takeInterrupted())
        assertNull(BackupStore(File(folder.root, "none")).takeInterrupted())
    }

    @Test
    fun copyAtMostStopsPastTheLimit() {
        val out = ByteArrayOutputStream()
        assertEquals(3L, copyAtMost(ByteArrayInputStream("abc".toByteArray()), out, 3))
        assertEquals(-1L, copyAtMost(ByteArrayInputStream("abcd".toByteArray()), ByteArrayOutputStream(), 3))
    }

    @Test
    fun backupNamesStayInsideTheFolder() {
        assertEquals("_.._etc_passwd", BackupStore.safeFileName("/../etc/passwd"))
        assertEquals("original", BackupStore.safeFileName("..."))
        val long = "a".repeat(300) + ".xlsx"
        val safe = BackupStore.safeFileName(long)
        assertTrue(safe.length <= 120)
        assertTrue(safe.endsWith(".xlsx"))
    }
}
