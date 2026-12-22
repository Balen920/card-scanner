package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class InventoryExportTest {
    private fun line(
        name: String, qty: Int = 1, cents: Int? = 100, number: String = "146", set: String = "Magic 2010 (M10)", variant: String = "",
    ) = CardLine(
        1, true, 4321, Game.MAGIC, name, "M10", set, number, "C", variant, "Normal", Condition.NM, "English", qty, cents, false, 0,
    )

    private fun parts(lines: List<CardLine>): Map<String, String> {
        val out = ByteArrayOutputStream()
        InventoryExport.write(lines, out)
        return ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() }
        }
    }

    private fun xml(text: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(text.byteInputStream()).documentElement

    private fun Element.all(tag: String) = getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

    /** The cells as someone opening the file would see them: address to value, with formulas as "=...". */
    private fun cells(lines: List<CardLine>): Map<String, String> {
        val parts = parts(lines)
        val strings = xml(parts.getValue("xl/sharedStrings.xml")).all("si").map { it.textContent }
        return xml(parts.getValue("xl/worksheets/sheet1.xml")).all("c").associate { cell ->
            val value = cell.all("v").firstOrNull()?.textContent.orEmpty()
            val formula = cell.all("f").firstOrNull()?.textContent
            cell.getAttribute("r") to when {
                formula != null -> "=$formula"
                cell.getAttribute("t") == "s" -> strings[value.toInt()]
                else -> value
            }
        }
    }

    @Test fun `has every part a spreadsheet program expects`() {
        val parts = parts(listOf(line("Lightning Bolt")))
        assertEquals(
            setOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/styles.xml",
                "xl/worksheets/sheet1.xml", "xl/sharedStrings.xml"),
            parts.keys,
        )
        parts.values.forEach { xml(it) } // all well-formed
    }

    @Test fun `one row per card with headings`() {
        val cells = cells(listOf(line("Lightning Bolt", qty = 3, cents = 110, variant = "Showcase")))
        assertEquals(
            listOf("Game", "Name", "Set", "Set code", "Number", "Version", "Rarity", "Finish", "Condition", "Language",
                "Quantity", "Price each", "Total", "TCGplayer"),
            ('A'..'N').map { cells["${it}1"] },
        )
        assertEquals(
            listOf("Magic", "Lightning Bolt", "Magic 2010 (M10)", "M10", "146", "Showcase", "C", "Normal", "Near Mint", "English", "3", "1.1"),
            ('A'..'L').map { cells["${it}2"] },
        )
        assertEquals("=K2*L2", cells["M2"])
        assertEquals("=HYPERLINK(\"https://www.tcgplayer.com/product/4321\",\"Open\")", cells["N2"])
    }

    @Test fun `collector numbers stay text so that 4 of 102 is not a date`() {
        val sheet = parts(listOf(line("Charizard", number = "4/10"))).getValue("xl/worksheets/sheet1.xml")
        assertTrue(Regex("""<c r="E2"[^>]*t="s"""").containsMatchIn(sheet))
    }

    @Test fun `special characters survive`() {
        val name = "Flabébé & <Friends> \"R&D's\" ★"
        assertEquals(name, cells(listOf(line(name)))["B2"])
        assertEquals("Odd name", cells(listOf(line("Odd\u0007 name")))["B2"])
    }

    @Test fun `a missing price is an empty cell, not zero`() {
        val cells = cells(listOf(line("Dinglehopper", cents = null)))
        assertNull(cells["L2"])
        assertNull(cells["M2"])
    }

    @Test fun `the last row adds everything up with live formulas`() {
        val cells = cells(listOf(line("A"), line("B"), line("C")))
        assertEquals("Total", cells["A5"])
        assertEquals("=SUBTOTAL(109,K2:K4)", cells["K5"])
        assertEquals("=SUBTOTAL(109,M2:M4)", cells["M5"])
    }

    @Test fun `each column is as wide as its longest entry and no wider`() {
        fun widths(lines: List<CardLine>) =
            xml(parts(lines).getValue("xl/worksheets/sheet1.xml")).all("col").map { it.getAttribute("width").toDouble() }
        val long = "Asmoranomardicadaistinaculdacar"
        val short = widths(listOf(line("Opt")))
        val wide = widths(listOf(line("Opt"), line(long)))
        assertEquals(14, short.size)
        assertEquals(XlsxWriter.width(long), wide[1], 0.01)
        assertTrue(wide[1] > short[1] + 10)
        assertEquals(short.filterIndexed { i, _ -> i != 1 }, wide.filterIndexed { i, _ -> i != 1 })
        // Nothing is cut off: every column fits its heading too.
        assertTrue(short[10] > XlsxWriter.width("Quantity"))
    }

    @Test fun `an empty selection still makes a valid file`() {
        val cells = cells(emptyList())
        assertEquals("Name", cells["B1"])
    }
}
