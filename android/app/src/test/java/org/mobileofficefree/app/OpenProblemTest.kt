package org.mobileofficefree.app

import java.io.FileNotFoundException
import java.util.zip.ZipException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mobileofficefree.engine.MoException

class OpenProblemTest {
    @Test
    fun aFileThatDoesNotOpenIsExplainedInThePersonsWords() {
        assertEquals(R.string.open_problem_damaged, openProblemOf(MoException.Open("not a valid zip package: invalid Zip archive: Could not find EOCD")))
        assertEquals(R.string.open_problem_damaged, openProblemOf(ZipException("bad header")))
        assertEquals(R.string.open_problem_gone, openProblemOf(FileNotFoundException("/storage/emulated/0/a.docx: open failed: ENOENT (No such file or directory)")))
        assertEquals(R.string.open_problem_gone, openProblemOf(IllegalStateException("no data")))
        // Android says "not found" for a file it does not let the app read, too.
        assertEquals(R.string.open_problem_denied, openProblemOf(FileNotFoundException("/data/x.docx: open failed: EACCES (Permission denied)")))
        assertEquals(R.string.open_problem_denied, openProblemOf(SecurityException("Permission Denial: reading …")))
        assertEquals(R.string.open_problem_password, openProblemOf(MoException.Open("'a.xlsx' is password-protected. Enter its password to open it.")))
        assertEquals(R.string.open_problem_memory, openProblemOf(OutOfMemoryError()))
        // Said in the app's words already (a PDF without pages), or unknown: its own message has to do.
        assertNull(openProblemOf(MoException.NoPages("bu PDF'in hiçbir sayfası okunamadı")))
        assertNull(openProblemOf(IllegalStateException("closed")))
    }
}
