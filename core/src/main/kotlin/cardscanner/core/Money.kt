package cardscanner.core

/** "$1,234.50", or "No price" when nobody knows what the card sells for. */
fun formatCents(cents: Int?): String = if (cents == null) "No price" else formatCents(cents.toLong())

fun formatCents(cents: Long): String {
    val dollars = (cents / 100).toString().reversed().chunked(3).joinToString(",").reversed()
    return "$" + dollars + "." + (cents % 100).toString().padStart(2, '0')
}

/** Reads a typed price: "2", "$2.50" and "2,50" all work. Null when it isn't one. */
fun parseDollars(text: String): Int? {
    var plain = text.trim().removePrefix("$").trim()
    // A comma is a decimal point when two digits follow it, otherwise it separates thousands.
    plain = if (Regex("^[0-9]+,[0-9]{2}$").matches(plain)) plain.replace(',', '.') else plain.replace(",", "")
    val (dollars, cents) = Regex("^([0-9]{0,6})(?:\\.([0-9]{0,2}))?$").matchEntire(plain)?.destructured ?: return null
    if (dollars.isEmpty() && cents.isEmpty()) return null
    return (dollars.ifEmpty { "0" }).toInt() * 100 + cents.padEnd(2, '0').toInt()
}
