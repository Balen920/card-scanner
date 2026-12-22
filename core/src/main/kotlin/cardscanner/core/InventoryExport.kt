package cardscanner.core

import cardscanner.core.XlsxWriter.Cell
import java.io.OutputStream

/** Turns cards into a spreadsheet. */
object InventoryExport {
    const val MIME_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    fun productUrl(cardId: Int) = "https://www.tcgplayer.com/product/$cardId"

    fun write(lines: List<CardLine>, out: OutputStream) {
        val rows = lines.mapIndexed { i, line ->
            val row = i + 2
            listOf(
                Cell.Text(line.game.title), Cell.Text(line.name), Cell.Text(line.setName), Cell.Text(line.setCode),
                Cell.Text(line.number), Cell.Text(line.variant), Cell.Text(line.rarity), Cell.Text(line.finish),
                Cell.Text(line.condition.title), Cell.Text(line.language), Cell.Count(line.qty.toLong()),
                line.cents?.let { Cell.Money(it.toLong()) } ?: Cell.Empty,
                line.totalCents?.let { Cell.Formula("K$row*L$row", Cell.Money(it)) } ?: Cell.Empty,
                Cell.Link(productUrl(line.cardId), "Open"),
            )
        }
        // SUBTOTAL 109 adds up only the rows a filter leaves visible.
        val end = lines.size + 1
        val last = if (lines.isEmpty()) null else List(HEADINGS.size) { i ->
            when (i) {
                0 -> Cell.Text("Total")
                10 -> Cell.Formula("SUBTOTAL(109,K2:K$end)", Cell.Count(lines.sumOf { it.qty.toLong() }))
                12 -> Cell.Formula("SUBTOTAL(109,M2:M$end)", Cell.Money(lines.sumOf { it.totalCents ?: 0L }))
                else -> Cell.Empty
            }
        }
        XlsxWriter("Cards", HEADINGS).write(rows, last, out)
    }

    private val HEADINGS = listOf(
        "Game", "Name", "Set", "Set code", "Number", "Version", "Rarity", "Finish", "Condition", "Language",
        "Quantity", "Price each", "Total", "TCGplayer",
    )
}
