package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FileActionTest {
    private val device = FileActionScope(forgets = false, selected = false)

    @Test
    fun oneFileGetsTheFullSetInOneOrderWithDeleteLast() {
        assertEquals(
            listOf(
                FileAction.OPEN, FileAction.EDIT, FileAction.SHARE, FileAction.OPEN_WITH, FileAction.OPEN_FOLDER,
                FileAction.RENAME, FileAction.DUPLICATE, FileAction.DETAILS, FileAction.SELECT, FileAction.DELETE,
            ),
            FileAction.availableForKinds(listOf(DocumentKind.WORD), device),
        )
        // A PDF has no editing mode of its own.
        assertFalse(FileAction.EDIT in FileAction.availableForKinds(listOf(DocumentKind.PDF), device))
    }

    @Test
    fun severalFilesGetOnlyWhatWorksOnSeveral() {
        val selected = FileActionScope(forgets = true, selected = true)
        assertEquals(
            listOf(FileAction.SHARE, FileAction.MERGE, FileAction.FORGET, FileAction.DELETE),
            FileAction.availableForKinds(listOf(DocumentKind.PDF, DocumentKind.PDF), selected),
        )
        // Combining takes only PDFs.
        assertEquals(
            listOf(FileAction.SHARE, FileAction.FORGET, FileAction.DELETE),
            FileAction.availableForKinds(listOf(DocumentKind.PDF, DocumentKind.WORD), selected),
        )
    }

    @Test
    fun theSelectionBarAndTheRowMenuAgreeForOneFile() {
        // One selected file: the bar's "More" sheet is the row's ⋮ sheet without "Select".
        val row = FileAction.availableForKinds(listOf(DocumentKind.SHEET), device)
        val bar = FileAction.availableForKinds(listOf(DocumentKind.SHEET), device.copy(selected = true))
        assertEquals(row - FileAction.SELECT, bar)
        assertEquals(listOf(FileAction.DELETE), FileAction.entries.filter { it.destructive })
        // "Open folder" sits right after "Open with another app" in both, and only for one file.
        assertEquals(row.indexOf(FileAction.OPEN_WITH) + 1, row.indexOf(FileAction.OPEN_FOLDER))
        assertEquals(bar.indexOf(FileAction.OPEN_WITH) + 1, bar.indexOf(FileAction.OPEN_FOLDER))
        assertFalse(FileAction.OPEN_FOLDER in FileAction.availableForKinds(listOf(DocumentKind.PDF, DocumentKind.PDF), device))
    }
}
