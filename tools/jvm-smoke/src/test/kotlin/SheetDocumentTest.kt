import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.mobileofficefree.engine.MoException
import org.mobileofficefree.engine.SheetDocument
import org.mobileofficefree.engine.SheetFindOptions
import org.mobileofficefree.engine.SheetSortKey
import org.mobileofficefree.engine.SheetLoss
import org.mobileofficefree.engine.nativeVersion

class SheetDocumentTest {
    @Test
    fun editsThroughCommandsAndRoundTripsXlsx() {
        assertTrue(nativeVersion().isNotEmpty())
        SheetDocument.blank().use { doc ->
            doc.execute("cell.set", """{"cell":"A1","input":"Gider"}""")
            doc.execute("cell.set", """{"cell":"B1","input":"750"}""")
            doc.execute("cell.set", """{"cell":"B2","input":"=B1*4"}""")
            assertEquals(listOf("Gider", "750", "", "3000"), doc.cellTexts(0u, 0u, 0u, 2u, 2u))
            assertEquals("=B1*4", doc.editText(0u, 1u, 1u))
            val bytes = doc.save("butce.xlsx")
            SheetDocument.open("butce.xlsx", bytes, null).use { back ->
                assertEquals(2u, back.usedSize(0u).rows)
                assertEquals("3000", back.cellTexts(0u, 1u, 1u, 1u, 1u).single())
                // Read whole: nothing cut, so saving over the file is allowed.
                assertTrue(back.truncatedSheets().isEmpty())
                assertEquals(null, back.sharedStringsKept())
                assertTrue(back.unreadSheets().isEmpty())
                assertTrue(back.skippedParts().isEmpty())
                assertTrue(back.losses().isEmpty())
                assertTrue(!back.openedIncomplete())
            }
        }
    }

    @Test
    fun tellsWhatSavingBackWouldNotKeep() {
        val bytes = SheetDocument.blank().use { doc ->
            doc.execute("cell.set", """{"cell":"A1","input":"Gelir"}""")
            doc.save("senaryo.xlsx")
        }
        // A what-if scenario: GridCraft neither reads nor writes it back.
        val withScenario = rezip(bytes, "xl/worksheets/sheet1.xml") {
            it.replace("</sheetData>", "</sheetData><scenarios><scenario name=\"İyi\" count=\"1\"><inputCells r=\"A1\" val=\"5\"/></scenario></scenarios>")
        }
        SheetDocument.open("senaryo.xlsx", withScenario, null).use { doc ->
            assertEquals(listOf(SheetLoss.OTHER), doc.losses())
            assertTrue(doc.openedIncomplete())
        }
    }

    /** [bytes] (a zip) with the text of entry [name] changed by [edit]. */
    private fun rezip(bytes: ByteArray, name: String, edit: (String) -> String): ByteArray {
        val out = ByteArrayOutputStream()
        var found = false
        ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
            ZipOutputStream(out).use { zout ->
                while (true) {
                    val entry = zin.nextEntry ?: break
                    var data = zin.readBytes()
                    if (entry.name == name) {
                        data = edit(data.toString(Charsets.UTF_8)).toByteArray(Charsets.UTF_8)
                        found = true
                    }
                    zout.putNextEntry(ZipEntry(entry.name))
                    zout.write(data)
                    zout.closeEntry()
                }
            }
        }
        assertTrue(found, "no $name")
        return out.toByteArray()
    }

    @Test
    fun turkishCsvSurvivesTheBoundary() {
        val bytes = "Şehir;İlçe\nİzmir;Karşıyaka\n".toByteArray(Charset.forName("windows-1254"))
        SheetDocument.open("liste.csv", bytes, null).use { doc ->
            assertEquals(listOf("Şehir", "İlçe", "İzmir", "Karşıyaka"), doc.cellTexts(0u, 0u, 0u, 2u, 2u))
        }
    }

    @Test
    fun turkishSemicolonCsvReadsAndSavesTheTurkishWay() {
        val csv = "Tarih;Tutar\n05.03.2026;1.234,56\n".toByteArray()
        SheetDocument.open("rapor.csv", csv, null).use { doc ->
            doc.setTurkish(true)
            assertEquals(listOf("05.03.2026", "1234,56"), doc.cellTexts(0u, 1u, 0u, 1u, 2u))
            assertEquals("05.03.2026", doc.editText(0u, 1u, 0u))
            val out = doc.saveTurkishCsv().toString(Charsets.UTF_8).removePrefix("\uFEFF")
            assertEquals(listOf("Tarih;Tutar", "05.03.2026;1234,56"), out.lines().filter { it.isNotEmpty() })
        }
    }

    @Test
    fun engineErrorsBecomeKotlinExceptions() {
        assertFailsWith<MoException.Open> { SheetDocument.open("bozuk.xlsx", byteArrayOf(1, 2, 3), null) }
        SheetDocument.blank().use { doc ->
            assertFailsWith<MoException.Command> { doc.execute("no.such.command", "{}") }
            assertFailsWith<MoException.NotFound> { doc.usedSize(7u) }
        }
    }

    @Test
    fun turkishInputAndLooks() {
        SheetDocument.blank().use { doc ->
            doc.setTurkish(true)
            doc.setInput(0u, 0u, "1.250,5")
            doc.setInput(1u, 0u, "=TOPLA(A1;0,5)")
            assertEquals(listOf("1250,5", "1251"), doc.cellTexts(0u, 0u, 0u, 2u, 1u))
            assertEquals("=TOPLA(A1;0,5)", doc.editText(0u, 1u, 0u))
            doc.execute("home.bold", """{"range":"A1"}""")
            assertEquals(true, doc.cellLooks(0u, 0u, 0u, 1u, 1u)[0].bold)
        }
    }

    @Test
    fun dataToolsCrossTheBoundary() {
        SheetDocument.blank().use { doc ->
            doc.setTurkish(true)
            for ((r, pair) in listOf("Ad" to "Puan", "Şule" to "2,5", "Ahmet" to "7").withIndex()) {
                doc.setInput(r.toUInt(), 0u, pair.first)
                doc.setInput(r.toUInt(), 1u, pair.second)
            }
            assertEquals(listOf(false), doc.hiddenSheets())
            assertEquals(listOf(0u, 0u, 2u, 1u), doc.currentRegion(1u, 1u))
            doc.sortRange("A1:B3", true, listOf(SheetSortKey(1u, true)))
            assertEquals(listOf("Ahmet", "Şule"), doc.cellTexts(0u, 1u, 0u, 2u, 1u))
            assertTrue(doc.sortColumn(1u, 0u, false))
            assertEquals(listOf("Şule", "Ahmet"), doc.cellTexts(0u, 1u, 0u, 2u, 1u))
            assertEquals("2.5", doc.engineValue("2,5"))
            val hits = doc.findCellsWith("şule", SheetFindOptions(matchCase = false, wholeCell = true, formulas = false, workbook = false))
            assertEquals(1, hits.size)
            doc.execute("data.validation", """{"range":"B2:B3","type":"whole","operator":"less","formula1":"10","errorMessage":"Az"}""")
            assertEquals("whole", doc.validationAt(1u, 1u)?.kind)
            assertEquals("Az", doc.validateInput(1u, 1u, "12")?.message)
            doc.setInput(4u, 0u, "=1/0")
            assertEquals("#DIV/0!", doc.cellError(0u, 4u, 0u))
            val pdf = doc.exportPdfWith(listOf(0u), """{"orientation":"landscape"}""", """{"preset":"wide"}""", true, null, false)
            assertTrue(pdf.size > 100)
        }
    }

    @Test
    fun cellLooksLinksAndSheetTabsCrossTheBoundary() {
        SheetDocument.blank().use { doc ->
            doc.setInput(0u, 0u, "Fiyat")
            doc.execute("home.fontSize", """{"range":"A1","size":16}""")
            doc.execute("home.fontName", """{"range":"A1","name":"Courier New"}""")
            doc.execute("home.strikethrough", """{"range":"A1","on":true}""")
            doc.execute("home.orientation", """{"range":"A1","angle":-90}""")
            doc.execute("home.increaseIndent", """{"range":"A1"}""")
            doc.execute("home.borders", """{"range":"A1","preset":"bottom","style":"double","color":"#FF0000"}""")
            val look = doc.cellLooks(0u, 0u, 0u, 1u, 1u)[0]
            assertEquals(16f, look.fontSize)
            assertEquals("Courier New", look.fontName)
            assertTrue(look.strike)
            assertEquals((-90).toShort(), look.rotation)
            assertEquals(1.toUByte(), look.indent)
            assertEquals(6u, look.borderStyles shr 24)
            assertEquals(0xFFFF0000u, look.bottomColor)

            doc.execute("home.insertSheet", """{"name":"Özet"}""")
            doc.execute("sheet.tabColor", """{"sheet":1,"color":"#0070C0"}""")
            doc.execute("sheet.hide", """{"sheet":0}""")
            val tabs = doc.sheetInfos()
            assertEquals(listOf("Sheet1", "Özet"), tabs.map { it.name })
            assertEquals(listOf(true, false), tabs.map { it.hidden })
            assertEquals(0xFF0070C0u, tabs[1].tabColor)
            doc.execute("sheet.unhide", """{"sheet":0}""")

            doc.execute("insert.link", """{"sheet":0,"cell":"B2","target":"https://example.org"}""")
            doc.execute("insert.link", """{"sheet":0,"cell":"B3","target":"'Özet'!C4"}""")
            val links = doc.links(0u)
            assertEquals(listOf(1.toUByte(), 0.toUByte()), links.map { it.kind })
            assertTrue(doc.cellLooks(0u, 1u, 1u, 1u, 1u)[0].link)
            val place = doc.followLink(links[1].target)
            assertEquals(listOf(1u, 3u, 2u), listOf(place.sheet, place.row, place.col))
            assertFailsWith<MoException.Command> { doc.followLink("https://example.org") }
        }
    }

    @Test
    fun saysWhatAnEditChangedAndGivesOnlyOddSizes() {
        SheetDocument.blank().use { doc ->
            assertTrue(doc.changes(0u).sheets, "the first look reports everything")
            doc.setInput(0u, 0u, "2")
            doc.setInput(300u, 1u, "=A1*3")
            doc.changes(0u)
            doc.setInput(0u, 0u, "5")
            val c = doc.changes(0u)
            assertTrue(c.cells && !c.allCells && !c.sizes && !c.sheets)
            // The typed cell and the formula far below it, as [first row, first column, last row, last column].
            assertEquals(listOf(0u, 0u, 0u, 0u, 300u, 1u, 300u, 1u), c.areas)
            assertTrue(!doc.changes(0u).cells)
            doc.execute("home.columnWidth", """{"cols": "C:C", "width": 120}""")
            doc.execute("home.hideRows", """{"rows": "5:5"}""")
            assertTrue(doc.changes(0u).sizes)
            val s = doc.sizes(0u)
            assertEquals(listOf(2u), s.colLines)
            assertEquals(listOf(120f), s.colSizes)
            assertEquals(listOf(4u), s.rowLines)
            assertEquals(listOf(0f), s.rowSizes)
        }
    }
}
