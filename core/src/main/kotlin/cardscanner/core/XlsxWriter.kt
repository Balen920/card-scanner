package cardscanner.core

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a one-sheet Excel file: bold headings that stay in view and can be filtered, columns
 * exactly as wide as their longest entry, and an optional bold last row.
 */
class XlsxWriter(private val sheetName: String, private val headings: List<String>) {

    sealed interface Cell {
        data object Empty : Cell
        class Text(val text: String) : Cell
        class Count(val value: Long) : Cell
        class Money(val cents: Long) : Cell
        class Link(val url: String, val label: String) : Cell

        /** [formula] without the equals sign; [result] is what programs show before calculating. */
        class Formula(val formula: String, val result: Cell) : Cell
    }

    fun write(rows: List<List<Cell>>, last: List<Cell>?, out: OutputStream) {
        val strings = LinkedHashMap<String, Int>()
        ZipOutputStream(out).use { zip ->
            fun part(name: String, content: Appendable.() -> Unit) {
                zip.putNextEntry(ZipEntry(name))
                val writer = zip.bufferedWriter()
                writer.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
                writer.content()
                writer.flush()
                zip.closeEntry()
            }
            part("[Content_Types].xml") { append(CONTENT_TYPES) }
            part("_rels/.rels") { append(ROOT_RELATIONS) }
            part("xl/workbook.xml") { append(WORKBOOK.replace("SHEET_NAME", escape(sheetName)).replace("LAST_CELL", "\$${column(headings.size - 1)}\$${rows.size + 1}")) }
            part("xl/_rels/workbook.xml.rels") { append(WORKBOOK_RELATIONS) }
            part("xl/styles.xml") { append(STYLES) }
            part("xl/worksheets/sheet1.xml") { sheet(rows, last, strings) }
            part("xl/sharedStrings.xml") {
                append("<sst xmlns=\"$MAIN\" uniqueCount=\"${strings.size}\">")
                for (text in strings.keys) append("<si><t xml:space=\"preserve\">").append(escape(text)).append("</t></si>")
                append("</sst>")
            }
        }
    }

    private fun Appendable.sheet(rows: List<List<Cell>>, last: List<Cell>?, strings: MutableMap<String, Int>) {
        val lastColumn = column(headings.size - 1)
        append("<worksheet xmlns=\"$MAIN\"><sheetViews><sheetView workbookViewId=\"0\">")
        append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews><cols>")
        headings.forEachIndexed { i, heading ->
            var width = width(heading, bold = true, extra = FILTER_BUTTON)
            for (row in rows) width = maxOf(width, width(shown(row[i])))
            last?.let { width = maxOf(width, width(shown(it[i]), bold = true)) }
            append("<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"$width\" customWidth=\"1\"/>")
        }
        append("</cols><sheetData>")
        row(1, headings.map { Cell.Text(it) }, strings, HEADING)
        rows.forEachIndexed { i, cells -> row(i + 2, cells, strings, 0) }
        last?.let { row(rows.size + 2, it, strings, LAST) }
        append("</sheetData><autoFilter ref=\"A1:$lastColumn${rows.size + 1}\"/>")
        append("<ignoredErrors><ignoredError sqref=\"A1:$lastColumn${rows.size + 2}\" numberStoredAsText=\"1\"/></ignoredErrors></worksheet>")
    }

    private fun Appendable.row(number: Int, cells: List<Cell>, strings: MutableMap<String, Int>, style: Int) {
        append("<row r=\"$number\">")
        cells.forEachIndexed { i, cell ->
            val address = "${column(i)}$number"
            fun start(kind: Int, type: String = "") = append("<c r=\"$address\" s=\"${if (style == HEADING) HEADING else style + kind}\"$type>")
            fun string(text: String) = strings.getOrPut(text) { strings.size }
            when (cell) {
                Cell.Empty -> if (style != 0) { start(PLAIN); append("</c>") }
                is Cell.Text -> if (cell.text.isNotEmpty()) { start(PLAIN, " t=\"s\""); append("<v>${string(cell.text)}</v></c>") }
                is Cell.Count -> { start(PLAIN); append("<v>${cell.value}</v></c>") }
                is Cell.Money -> { start(MONEY); append("<v>${dollars(cell.cents)}</v></c>") }
                is Cell.Link -> {
                    start(LINK, " t=\"str\"")
                    append("<f>").append(escape("HYPERLINK(\"${cell.url}\",\"${cell.label}\")")).append("</f>")
                    append("<v>").append(escape(cell.label)).append("</v></c>")
                }
                is Cell.Formula -> {
                    start(if (cell.result is Cell.Money) MONEY else PLAIN)
                    append("<f>").append(escape(cell.formula)).append("</f><v>")
                    append(when (val result = cell.result) {
                        is Cell.Money -> dollars(result.cents)
                        is Cell.Count -> result.value.toString()
                        else -> ""
                    })
                    append("</v></c>")
                }
            }
        }
        append("</row>")
    }

    companion object {
        /** The width, in Excel's units, that shows [text] completely and not a pixel more. */
        fun width(text: String, bold: Boolean = false, extra: Int = 0): Double {
            var pixels = 0.0
            for (c in text) pixels += (if (c.code in 32..126) CALIBRI[c.code - 32] else 800) / 100.0
            if (bold) pixels *= 1.05
            val whole = kotlin.math.ceil(pixels).toInt() + extra + 5 // Excel's own margins
            return Math.floorDiv(whole * 256, 7) / 256.0 + 1 / 256.0
        }

        private fun shown(cell: Cell): String = when (cell) {
            Cell.Empty -> ""
            is Cell.Text -> cell.text
            is Cell.Count -> cell.value.toString()
            is Cell.Money -> formatCents(cell.cents)
            is Cell.Link -> cell.label
            is Cell.Formula -> shown(cell.result)
        }

        private fun column(index: Int): String =
            if (index < 26) "${'A' + index}" else column(index / 26 - 1) + ('A' + index % 26)

        private fun dollars(cents: Long) = java.math.BigDecimal.valueOf(cents, 2).stripTrailingZeros().toPlainString()

        private fun escape(text: String): String = buildString(text.length) {
            for (c in text) when {
                c == '&' -> append("&amp;")
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                c == '"' -> append("&quot;")
                c < ' ' && c != '\t' && c != '\n' -> Unit // not allowed in the file format
                else -> append(c)
            }
        }

        // Cell styles, in the order of cellXfs below.
        private const val PLAIN = 0
        private const val MONEY = 1
        private const val LINK = 2
        private const val LAST = 3 // the same three again, bold with a line above
        private const val HEADING = 6

        private const val FILTER_BUTTON = 18 // pixels
        private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        private const val RELATIONS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

        /** Letter widths of Excel's standard font (Calibri 11) in hundredths of a pixel, from space to tilde. */
        private val CALIBRI = intArrayOf(
            332, 478, 588, 730, 743, 1048, 1000, 324, 445, 445, 730, 730, 366, 449, 370, 566, 743, 743, 743, 743, 743, 743, 743,
            743, 743, 743, 392, 392, 730, 730, 730, 680, 1311, 849, 798, 782, 902, 716, 674, 925, 914, 370, 468, 762, 617, 1254,
            947, 971, 758, 987, 796, 674, 715, 941, 832, 1305, 761, 715, 687, 450, 566, 450, 730, 730, 427, 703, 771, 620, 771,
            730, 448, 690, 771, 337, 351, 667, 337, 1172, 771, 773, 771, 771, 511, 574, 491, 771, 662, 1048, 635, 664, 579, 461,
            675, 461, 730,
        )

        private const val CONTENT_TYPES = "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
            "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
            "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
            "<Override PartName=\"/xl/sharedStrings.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml\"/>" +
            "</Types>"
        private const val ROOT_RELATIONS = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"$RELATIONS/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>"
        private const val WORKBOOK = "<workbook xmlns=\"$MAIN\" xmlns:r=\"$RELATIONS\">" +
            "<sheets><sheet name=\"SHEET_NAME\" sheetId=\"1\" r:id=\"rId1\"/></sheets>" +
            "<definedNames><definedName name=\"_xlnm._FilterDatabase\" localSheetId=\"0\" hidden=\"1\">'SHEET_NAME'!\$A\$1:LAST_CELL</definedName></definedNames>" +
            "<calcPr calcId=\"191029\" fullCalcOnLoad=\"1\"/></workbook>"
        private const val WORKBOOK_RELATIONS = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"$RELATIONS/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
            "<Relationship Id=\"rId2\" Type=\"$RELATIONS/styles\" Target=\"styles.xml\"/>" +
            "<Relationship Id=\"rId3\" Type=\"$RELATIONS/sharedStrings\" Target=\"sharedStrings.xml\"/></Relationships>"
        private const val STYLES = "<styleSheet xmlns=\"$MAIN\">" +
            "<numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"&quot;\$&quot;#,##0.00\"/></numFmts>" +
            "<fonts count=\"3\"><font><sz val=\"11\"/><name val=\"Calibri\"/><family val=\"2\"/></font>" +
            "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/><family val=\"2\"/></font>" +
            "<font><u/><sz val=\"11\"/><color rgb=\"FF0563C1\"/><name val=\"Calibri\"/><family val=\"2\"/></font></fonts>" +
            "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>" +
            "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFE7EBF0\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>" +
            "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>" +
            "<border><left/><right/><top style=\"thin\"><color auto=\"1\"/></top><bottom/><diagonal/></border></borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"7\">" +
            "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
            "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>" +
            "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>" +
            "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\"/>" +
            "<xf numFmtId=\"164\" fontId=\"1\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\"/>" +
            "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\"/>" +
            "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"/>" +
            "</cellXfs><cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"
    }
}
