package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mobileofficefree.engine.MoException

class PasswordTest {
    @Test
    fun onlyOfficePackagesCarryAPassword() {
        for (name in listOf("Teklif.docx", "BÜTÇE.XLSX", "makro.xlsm", "sunu.pptx")) assertTrue(name, canCarryPassword(name))
        // Saved in these formats the password would be lost without a word.
        for (name in listOf("eski.doc", "eski.xls", "not.txt", "belge.odt", "karar.udf", "tablo.csv", "adsız")) assertFalse(name, canCarryPassword(name))
    }

    @Test
    fun anOldLockIsExplained() {
        val said = "'a.xls' uses RC4 encryption, which the engine can't open yet. Remove the password in Excel and try again."
        assertEquals(R.string.open_problem_encryption, openProblemOf(MoException.Open(said)))
    }
}
