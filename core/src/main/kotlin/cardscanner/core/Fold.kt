package cardscanner.core

import java.text.Normalizer

/** Reduces text to a form where small printing and reading differences disappear. */
object Fold {
    /** Lower case, no accents or punctuation, single spaces: "Zimone, All-Questioning" -> "zimone all questioning". */
    fun normalize(text: String): String {
        val plain = if (text.all { it.code < 128 }) text else Normalizer.normalize(text, Normalizer.Form.NFD)
        val out = StringBuilder(plain.length)
        for (raw in plain) {
            when (val c = raw.lowercaseChar()) {
                in 'a'..'z', in '0'..'9' -> out.append(c)
                '|' -> out.append('l')
                'æ' -> out.append("ae")
                'œ' -> out.append("oe")
                'ø' -> out.append('o')
                'ß' -> out.append("ss")
                '\'', '’', '‘', '`', '´' -> Unit // Urza's = Urzas
                '&' -> {
                    out.space()
                    out.append("and ")
                }
                else -> when {
                    Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> Unit
                    c.isLetter() -> out.append(c)
                    else -> out.space()
                }
            }
        }
        if (out.endsWith(' ')) out.setLength(out.length - 1)
        return out.toString()
    }

    /** [normalize], then letters that text recognition mixes up become the same letter. */
    fun fold(text: String): String {
        val plain = normalize(text)
        val out = StringBuilder(plain.length)
        var i = 0
        while (i < plain.length) {
            val next = if (i + 1 < plain.length) plain[i + 1] else ' '
            when {
                plain[i] == 'r' && next == 'n' -> { out.append('m'); i++ }
                plain[i] == 'v' && next == 'v' -> { out.append('w'); i++ }
                else -> out.append(lookalike(plain[i]))
            }
            i++
        }
        return out.toString()
    }

    private fun lookalike(c: Char): Char = when (c) {
        '0' -> 'o'
        '1', 'l' -> 'i'
        '2' -> 'z'
        '3' -> 'e'
        '4' -> 'a'
        '5' -> 's'
        '7' -> 't'
        '8' -> 'b'
        '6', '9', 'q' -> 'g'
        else -> c
    }

    private fun StringBuilder.space() {
        if (isNotEmpty() && !endsWith(' ')) append(' ')
    }
}
