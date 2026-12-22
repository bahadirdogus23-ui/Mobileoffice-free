package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetDataLogicTest {
    @Test
    fun aSortWorksOnTheSelectedBlockElseTheTableAroundTheCell() {
        val region = SheetBlock(2, 0, 9, 3)
        assertEquals(region, sortBlock(SheetBlock(4, 1, 4, 1), region))
        val picked = SheetBlock(3, 1, 6, 2)
        assertEquals(picked, sortBlock(picked, region))
        assertEquals("A3:D10", region.a1)
        assertEquals("C5", SheetBlock(4, 2, 4, 2).a1)
        assertEquals(SheetBlock(2, 0, 9, 3), SheetBlock.of(listOf(2, 0, 9, 3)))
        assertNull(SheetBlock.of(listOf(1, 2)))
        assertEquals(SheetBlock(0, 1, 4, 2), SheetBlock.parse("'Gelir gider'!\$B\$1:\$C\$5"))
    }

    @Test
    fun headingsAreGuessedAsExcelDoes() {
        assertTrue(looksLikeHeader(listOf("Ad", "Tutar"), listOf("Ahmet", "1.250,5")))
        assertTrue(looksLikeHeader(listOf("Ad", "Şehir"), listOf("Ahmet", "")))
        assertFalse(looksLikeHeader(listOf("Ad", "2026"), listOf("Ahmet", "5")))
        assertFalse(looksLikeHeader(listOf("Ad", ""), listOf("Ahmet", "5")))
        assertFalse(looksLikeHeader(listOf("Ad"), emptyList()))
        assertTrue(looksNumeric("-12,5%"))
        assertTrue(looksNumeric("1.250.000"))
        assertFalse(looksNumeric("A1"))
    }

    @Test
    fun sortLevelsStayInsideTheBlockWithoutRepeats() {
        val block = SheetBlock(0, 1, 9, 3)
        val levels = listOf(SortLevel(2), SortLevel(0), SortLevel(2, descending = true), SortLevel(3, descending = true))
        assertEquals(listOf(SortLevel(2), SortLevel(3, descending = true)), usableLevels(levels, block))
        assertEquals(32, usableLevels((0 until 40).map { SortLevel(it) }, SheetBlock(0, 0, 1, 50)).size)
    }

    @Test
    fun filterConditionsBecomeEngineParameters() {
        assertEquals("""{"custom":{"op":">","value":"1,5"}}""", filterRuleJson(FilterOp.GREATER, " 1,5 "))
        assertEquals("""{"custom":{"op":"contains","value":"Ank"}}""", filterRuleJson(FilterOp.CONTAINS, "Ank"))
        assertEquals("""{"custom":{"op":">=","value":"1","op2":"<=","value2":"5","and":true}}""", filterRuleJson(FilterOp.BETWEEN, "1", "5"))
        assertNull(filterRuleJson(FilterOp.BETWEEN, "1", ""))
        assertNull(filterRuleJson(FilterOp.EQUALS, " "))
        assertEquals("""{"top":{"count":3,"bottom":true,"percent":false}}""", filterRuleJson(FilterOp.BOTTOM, "", count = 3))
        assertNull(filterRuleJson(FilterOp.TOP, "", count = 0))
        assertEquals("""{"aboveAverage":false}""", filterRuleJson(FilterOp.BELOW_AVERAGE, ""))
    }

    @Test
    fun pasteSpecialAndSeriesParameters() {
        assertEquals("""{"what":"values","transpose":true,"skipBlanks":false}""", pasteSpecialJson(PasteWhat.VALUES, transpose = true))
        assertEquals(
            """{"range":"A1:A10","direction":"columns","type":"linear","step":0.5,"stop":4}""",
            fillSeriesJson("A1:A10", SeriesForm(step = "0,5", stop = "4"), 0.5, 4.0),
        )
        assertEquals(
            """{"range":"B2:H2","direction":"rows","type":"date","step":1,"dateUnit":"month"}""",
            fillSeriesJson("B2:H2", SeriesForm(direction = "rows", type = "date", unit = "month"), 1.0, null),
        )
        assertNull(fillSeriesJson("A1:A3", SeriesForm(step = "x"), null, null))
        val one = SheetBlock(1, 1, 1, 1)
        assertNull(seriesBlock(one, SeriesForm()))
        assertEquals(SheetBlock(1, 1, 10_000, 1), seriesBlock(one, SeriesForm(stop = "50")))
        assertEquals(SheetBlock(1, 1, 1, 10_000), seriesBlock(one, SeriesForm(direction = "rows", stop = "50")))
        assertEquals(SheetBlock(1, 16_380, 1, 16_383), seriesBlock(SheetBlock(1, 16_380, 1, 16_380), SeriesForm(direction = "rows", stop = "50")))
        assertEquals(SheetBlock(1, 1, 5, 1), seriesBlock(SheetBlock(1, 1, 5, 1), SeriesForm()))
    }

    @Test
    fun validationRulesBecomeEngineParameters() {
        val engine = { s: String -> if (s == "0,5") "0.5" else if (s == "01.02.2026") "46054" else s.trim() }
        val decimal = ValidationForm(kind = "decimal", operator = "between", formula1 = "0,5", formula2 = "10", inputMessage = " Bir tutar ")
        assertTrue(decimal.complete)
        assertEquals(
            """{"range":"B2:B9","type":"decimal","operator":"between","formula1":"0.5","formula2":"10","ignoreBlank":true,"inputTitle":"","inputMessage":"Bir tutar","errorStyle":"stop","errorTitle":"","errorMessage":""}""",
            validationJson("B2:B9", decimal, engine),
        )
        assertFalse(decimal.copy(formula2 = "").complete)
        assertTrue(decimal.copy(operator = "greater", formula2 = "").complete)
        val date = ValidationForm(kind = "date", operator = "greaterOrEqual", formula1 = "01.02.2026", errorStyle = "warning")
        assertTrue(validationJson("C1", date, engine).contains(""""formula1":"46054""""))
        assertFalse(validationJson("C1", date, engine).contains("formula2"))
        val list = ValidationForm(kind = "list", formula1 = "Evet; Hayır ;\"Belki\"")
        assertTrue(validationJson("D1", list, engine).contains(""""formula1":"Evet,Hayır,Belki","dropdown":true"""))
        assertEquals("1,5,2", listSource("1,5,2"))
        assertEquals("1,5", listSource("1,5;"))
        assertEquals("=\$A\$1:\$A\$5", listSource(" =\$A\$1:\$A\$5"))
        assertFalse(ValidationForm(kind = "list", formula1 = " ; ").complete)
        assertTrue(validationJson("E1", ValidationForm(kind = "custom", formula1 = "A1>5"), engine).contains(""""formula1":"=A1>5""""))
    }

    @Test
    fun conditionalFormattingRules() {
        assertEquals("""{"type":"cellIs","operator":"greater","value":"10","preset":"lightRedFillDarkRedText"}""", cfRuleJson(CfKind.GREATER, "10"))
        assertEquals(
            """{"type":"cellIs","operator":"between","value":"1","value2":"5","preset":"greenFillDarkGreenText"}""",
            cfRuleJson(CfKind.BETWEEN, "1", "5", preset = "greenFillDarkGreenText"),
        )
        assertNull(cfRuleJson(CfKind.BETWEEN, "1", ""))
        assertEquals("""{"type":"containsText","text":"Ankara","preset":"lightRedFillDarkRedText"}""", cfRuleJson(CfKind.CONTAINS, " Ankara "))
        assertEquals("""{"type":"top10","rank":3,"bottom":true,"preset":"lightRedFillDarkRedText"}""", cfRuleJson(CfKind.BOTTOM, "", count = 3))
        assertEquals("""{"type":"dataBar","color":"#638EC6"}""", cfRuleJson(CfKind.DATA_BAR, ""))
        val rule = CfRuleInfo(2, "CellIs", listOf("B2:B9", "D4"), operator = "Between", values = listOf("1", "5"))
        assertTrue(rule.touches(SheetBlock(3, 3, 3, 3)))
        assertFalse(rule.touches(SheetBlock(0, 0, 0, 0)))
        assertEquals(CfKind.BETWEEN, CfKind.of(rule))
        assertEquals(CfKind.BOTTOM, CfKind.of(CfRuleInfo(0, "Top10", listOf("A1"), values = listOf("bottom", "3"))))
        assertNull(CfKind.of(CfRuleInfo(0, "Expression", listOf("A1"))))
        assertEquals(listOf(0, 1, 2), cfMoveBack(3))
        assertEquals(emptyList<Int>(), cfMoveBack(0))
    }

    @Test
    fun definedNamesFollowExcelsRules() {
        for (ok in listOf("Toplam", "KDV_Oranı", "_gizli", "Satış.2026", "A1B", "XFE1")) assertTrue(ok, validDefinedName(ok))
        for (bad in listOf("", "1Yıl", "A1", "xfd100", "R1C1", "R", "c", "Toplam Tutar", "a-b")) assertFalse(bad, validDefinedName(bad))
        assertEquals(CellTarget("Sayfa1", 0, 0, 4, 1), nameTarget("=Sayfa1!\$A\$1:\$B\$5"))
        assertNull(nameTarget("=0,18"))
        assertNull(nameTarget("=SUM(A1:A2)"))
    }

    @Test
    fun formulaErrorsAreRecognised() {
        assertEquals(FormulaError.DIV0, formulaError("#DIV/0!"))
        assertEquals(FormulaError.NA, formulaError("#n/a"))
        assertEquals(FormulaError.OTHER, formulaError("#BLOCKED!"))
        assertNull(formulaError(null))
        assertNull(formulaError("12"))
        assertEquals("#YOK", turkishErrorName("#N/A"))
        assertEquals("#SAYI/0!", turkishErrorName("#DIV/0!"))
    }

    @Test
    fun jsonTextEscapes() {
        assertEquals("""{"a":"x\"y\\z\n","b":[1,2.5,null,true]}""", jsonText(mapOf("a" to "x\"y\\z\n", "b" to listOf(1, 2.5, null, true))))
        assertEquals("\"\\u0001\"", jsonText("\u0001"))
    }
}
