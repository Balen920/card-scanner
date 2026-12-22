package cardscanner.core

/** One line of recognized text. Positions are fractions of the card: 0,0 is its top left corner, 1,1 the bottom right. */
class OcrLine(
    val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float,
    /** What [FoilMark] says about the mark between set code and language, if they are in this line. */
    val mark: Boolean? = null,
    /** Whether the card it is on lies upside down. */
    val turned: Boolean = false,
) {
    val middle: Float get() = (top + bottom) / 2
    val height: Float get() = bottom - top

    /** The same line on a card that lies the other way round. */
    internal fun turnedAround() = OcrLine(text, 1 - right, 1 - bottom, 1 - left, 1 - top, mark, !turned)
}

/**
 * A collector number seen on a card. A [strong] one is unlikely to be anything else; "3/3" could
 * just as well be a creature's power and toughness.
 */
data class NumberToken(
    val number: String,
    val total: String? = null,
    val setCode: String? = null,
    val strong: Boolean = false,
    /** Set when only this game writes numbers this way. */
    val game: Game? = null,
)

/** What could be made out in one picture. Any part may be missing or wrong; [Matcher] weighs it. */
class Reading(
    /** Card names that fit, best first. */
    val names: List<NameHit>,
    val numbers: List<NumberToken>,
    /** Magic set codes, already checked against the real ones. */
    val setCodes: Set<String>,
    /** The latest year in the copyright line. */
    val year: Int?,
    /** The artist is credited with "Illus.", as on old cards. */
    val illus: Boolean,
    /** How many typical words of each game were seen. */
    val hints: Map<Game, Int>,
    /** The only game that was looked for; null for any. */
    val lock: Game? = null,
    /** What the mark beside the set code of a Magic card says: true for foil. */
    val mark: Boolean? = null,
)

private const val LANGUAGE = "(?:EN|FR|DE|IT|ES|SP|PT|JP|JA|KR|KO|RU|CS|CT|ZH)"

/** "KLD • EN SCOTT MURPHY". With the dot in between, the artist may stick to the language. */
internal val SET_CODE = Regex(
    "(?<![A-Za-z0-9])([A-Za-z0-9]{3,5})(?:\\s?[^A-Za-z0-9\\s]{1,2}\\s?($LANGUAGE)|\\s?($LANGUAGE)(?![A-Za-z0-9]))",
)

/** Picks the useful parts out of the text on a card. */
class CardReader(private val catalog: Catalog) {

    fun read(lines: List<OcrLine>, lock: Game? = null): Reading {
        val sorted = lines.filter { it.text.isNotBlank() }.sortedBy { it.middle }
        val numbers = LinkedHashSet<NumberToken>()
        val setCodes = LinkedHashSet<String>()
        var year: Int? = null
        var illus = false
        var mark: Boolean? = null
        for (line in sorted) {
            val copyright = isCopyright(line.text)
            readNumbers(line.text, copyright, numbers)
            if (line.middle > 0.7f) readSetCodes(line.text).takeIf { it.isNotEmpty() }?.let {
                setCodes += it
                mark = line.mark
            }
            readYear(line.text, copyright)?.let { year = maxOf(year ?: 0, it) }
            if (Fold.fold(line.text).contains(ILLUS)) illus = true
        }
        val hints = readHints(sorted, numbers, setCodes)
        return Reading(readNames(sorted, lock, hints, numbers, setCodes), numbers.toList(), setCodes, year, illus, hints, lock, mark)
    }

    // --- Numbers -------------------------------------------------------------------------------

    private fun readNumbers(text: String, copyright: Boolean, into: MutableSet<NumberToken>) {
        for (match in SLASH.findAll(text)) {
            val (number, total) = match.destructured
            if ((number + total).none { it.isDigit() }) continue // "and/or"
            // Lorcana continues with the language and the set: "42/204 • EN • 1"
            val setCode = LORCANA_SET.find(text.substring(match.range.last + 1))
                ?.let { forms(it.groupValues[1]).firstOrNull() }
            // Totals never end in a letter; one that does has picked up part of a symbol: "198L"
            val cleanTotal = total.trimEnd { it.isLetter() && it !in "OoIlSBZ" }.ifEmpty { total }
            for (t in forms(cleanTotal)) for (n in forms(number)) {
                val strong = setCode != null || t.first().isLetter() || (t.toIntOrNull() ?: 0) >= 20
                into += NumberToken(n, t, setCode, strong, if (setCode != null) Game.LORCANA else null)
            }
        }
        for (match in LOST_SLASH.findAll(text)) {
            if (match.value.count { it.isDigit() } < 4) continue // a word like "SOLIDO"
            val number = digits(match.groupValues[1]) ?: continue
            val total = digits(match.groupValues[2]) ?: continue
            into += NumberToken(CollectorNumber.key(number), CollectorNumber.key(total))
        }
        for (match in PROMO.findAll(text)) {
            val number = digits(match.groupValues[2]) ?: continue
            into += NumberToken(CollectorNumber.key(match.groupValues[1] + number), strong = true, game = Game.POKEMON)
            into += NumberToken(CollectorNumber.key(number), strong = true, game = Game.POKEMON)
        }
        if (copyright) return // the four digits there are a year
        for (match in FOUR_DIGITS.findAll(text)) {
            val (rarity, number) = match.destructured
            val value = digits(number) ?: continue
            if (number.none { it.isDigit() } || (rarity.isEmpty() && !value.startsWith("0"))) continue
            into += NumberToken(CollectorNumber.key(value), strong = true, game = Game.MAGIC)
        }
    }

    /** The ways a badly read number can be meant: "S8" is 58, or number 8 of a series called S. */
    private fun forms(raw: String): List<String> {
        val found = ArrayList<String>(2)
        digits(raw)?.let { found += CollectorNumber.key(it) }
        val letters = raw.takeWhile { it.isLetter() }
        if (letters.length in 1..4 && letters.length < raw.length) {
            digits(raw.substring(letters.length))?.let { found += CollectorNumber.key(letters + it) }
        }
        if (raw.length > 1 && raw.last().isLetter()) {
            digits(raw.dropLast(1))?.let { found += CollectorNumber.key(it + raw.last()) }
        }
        return found.distinct()
    }

    /** [raw] with letters that look like digits replaced, or null when something else is in it. */
    private fun digits(raw: String): String? {
        val out = StringBuilder(raw.length)
        for (c in raw) {
            out.append(
                when (c) {
                    in '0'..'9' -> c
                    'O', 'o', 'D' -> '0'
                    'I', 'l', '|', 'i' -> '1'
                    'Z', 'z' -> '2'
                    'S', 's' -> '5'
                    'G' -> '6'
                    'B' -> '8'
                    else -> return null
                },
            )
        }
        return out.toString()
    }

    // --- Set code, year, game --------------------------------------------------------------------

    private fun readSetCodes(text: String): List<String> = SET_CODE.findAll(text)
        .flatMap { catalog.setsByCode(Game.MAGIC, it.groupValues[1]) }.map { it.code }.distinct().toList()

    private fun isCopyright(text: String): Boolean {
        if ('©' in text) return true
        val plain = Fold.fold(text)
        return COPYRIGHT_WORDS.any { it in plain }
    }

    private fun readYear(text: String, copyright: Boolean): Int? {
        if (!copyright && !YEAR_RANGE.containsMatchIn(text)) return null
        return YEAR.findAll(text).map { it.value.toInt() }.filter { it in 1993..2099 }.maxOrNull()
    }

    private fun readHints(lines: List<OcrLine>, numbers: Set<NumberToken>, setCodes: Set<String>): Map<Game, Int> {
        val all = Fold.fold(lines.joinToString(" ") { it.text })
        val pokemon = POKEMON_WORDS.count { it in all }
        val lorcana = (if (DISNEY in all) 1 else 0) + (if (numbers.any { it.setCode != null }) 1 else 0)
        // Early Pokémon cards were printed by Wizards of the Coast too.
        val magic = (if (WIZARDS in all && pokemon == 0) 1 else 0) + (if (setCodes.isNotEmpty() && pokemon == 0) 1 else 0)
        return buildMap {
            if (magic > 0) put(Game.MAGIC, magic)
            if (pokemon > 0) put(Game.POKEMON, pokemon)
            if (lorcana > 0) put(Game.LORCANA, lorcana)
        }
    }

    // --- Names -----------------------------------------------------------------------------------

    private class Title(val text: String, val middle: Float, val rank: Int)

    private fun readNames(
        lines: List<OcrLine>, lock: Game?, hints: Map<Game, Int>, numbers: Set<NumberToken>, setCodes: Set<String>,
    ): List<NameHit> {
        val obvious = hints.maxByOrNull { it.value }
            ?.takeIf { top -> hints.all { it.key == top.key || it.value * 2 <= top.value } }?.key
        val best = LinkedHashMap<CardName, Float>()
        fun note(name: CardName, fit: Float, title: Title) {
            val otherGame = obvious != null && obvious != name.game && lock == null
            val score = fit * place(name.game, title) * (if (otherGame) 0.8f else 1f)
            if (score > (best[name] ?: 0f)) best[name] = score
        }
        val titles = titles(lines, lorcana = lock == null || lock == Game.LORCANA)
        for (title in titles) for (hit in catalog.findNames(title.text, lock, 6)) note(hit.name, hit.score, title)
        // A number can point at a card whose name is hard to read, or that shares its first name
        // with dozens of others. It still has to resemble the title to count, or at least be part
        // of it: "Team Rocket's" is small print, and "ex" a logo.
        val numbered = namesWithNumber(numbers, setCodes, lock)
        for (name in numbered) for (title in titles) {
            note(name, catalog.fit(name, title.text), title)
            if (place(name.game, title) == 1f) note(name, PART_OF_NAME * catalog.fitAsPart(name, title.text), title)
        }

        val ranked = best.map { NameHit(it.key, it.value) }.sortedByDescending { it.score }
        return ranked.filterIndexed { i, hit -> i < 8 || hit.name in numbered }
    }

    private fun namesWithNumber(numbers: Set<NumberToken>, setCodes: Set<String>, lock: Game?): Set<CardName> {
        val names = LinkedHashSet<CardName>()
        for (token in numbers) for (game in Game.entries) {
            if ((lock != null && lock != game) || (token.game != null && token.game != game)) continue
            if (game == Game.MAGIC && setCodes.isEmpty()) continue // hundreds of sets have a number 86
            catalog.byNumber(game, token.number).filter { printing ->
                when {
                    game == Game.MAGIC -> printing.set.code in setCodes
                    token.setCode != null -> token.setCode == printing.set.code || token.total == printing.totalKey
                    token.total != null -> token.total == printing.totalKey
                    else -> token.strong
                }
            }.mapTo(names) { it.name }
        }
        return names
    }

    /** Names sit at the top of Magic and Pokémon cards and just below the picture on Lorcana cards. */
    private fun place(game: Game, title: Title): Float {
        val y = title.middle
        return if (game == Game.LORCANA) {
            if (y in 0.48f..0.70f) 1f else if (y in 0.40f..0.78f) 0.9f else 0.75f
        } else {
            if (y < 0.16f || (y < 0.35f && title.rank <= 1)) 1f else if (y < 0.30f) 0.9f else 0.75f
        }
    }

    private fun titles(lines: List<OcrLine>, lorcana: Boolean): List<Title> {
        val titles = ArrayList<Title>()
        fun add(text: String, middle: Float, rank: Int) {
            val title = cleanTitle(text) ?: return
            if (title.length <= (if (middle < 0.2f) 60 else 45)) titles += Title(title, middle, rank)
        }
        lines.forEachIndexed { rank, line ->
            add(line.text, line.middle, rank)
            val inTitleArea = line.middle < 0.2f || line.middle in 0.45f..0.75f
            if (!inTitleArea) return@forEachIndexed
            // The same row, read as separate pieces.
            var row = line.text
            var end = line
            for (next in lines.filter { sameRow(line, it) && it.left > line.left }.sortedBy { it.left }) {
                if (next.left < end.left) continue
                row += " " + next.text
                end = next
                add(row, line.middle, rank)
            }
            // Lorcana prints the name in two rows: "ELSA" over "Snow Queen".
            if (lorcana && line.middle > 0.45f) {
                lines.drop(rank + 1).firstOrNull { !sameRow(line, it) }
                    ?.takeIf { it.top - line.bottom < 0.04f }
                    ?.let { add(line.text + " " + it.text, line.middle, rank) }
            }
        }
        return titles
    }

    private fun sameRow(a: OcrLine, b: OcrLine) =
        a !== b && kotlin.math.abs(a.middle - b.middle) < 0.5f * minOf(a.height, b.height)

    /** Removes what Pokémon cards print beside the name; null when the line isn't a title at all. */
    private fun cleanTitle(text: String): String? {
        val evolves = EVOLVES.find(text)
        val title = (if (evolves != null) text.substring(0, evolves.range.first) else text)
            .replace(STAGE, "").replace(HIT_POINTS, "").trim()
        return title.takeIf { it.isNotEmpty() && !it.startsWith("Put ") }
    }

    private companion object {
        const val PART_OF_NAME = 0.9f
        const val DIGIT = "[0-9OoDIil|ZzSsGB]"
        val SLASH = Regex("(?<![A-Za-z0-9/])([A-Za-z0-9|]{1,8})\\s?/\\s?([A-Za-z0-9|]{1,5})(?![A-Za-z0-9/])")
        val LOST_SLASH = Regex("(?<![A-Za-z0-9/])($DIGIT{3})[1Il|70]?($DIGIT{3})(?![A-Za-z0-9/])")
        val FOUR_DIGITS = Regex("(?<![A-Za-z0-9/])(?:([CURMLSTP])\\s?)?($DIGIT{4})(?![A-Za-z0-9/])")
        val PROMO = Regex("(?<![A-Za-z0-9])(SWSH|SM|XY|BW|DP|HGSS|SVP|SVE|MEP|MEE)\\s?(?:EN\\s?)?($DIGIT{1,3})(?![A-Za-z0-9/])")
        val LORCANA_SET = Regex("^\\s?[^A-Za-z0-9]{0,3}\\s?$LANGUAGE\\s?[^A-Za-z0-9]{0,3}\\s?([A-Z]?$DIGIT{1,2})(?![A-Za-z0-9])")
        val YEAR = Regex("(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])")
        val YEAR_RANGE = Regex("(?<![0-9])19[0-9]{2}\\s?[-–—]\\s?(?:19|20)[0-9]{2}(?![0-9])")
        val STAGE = Regex("^\\s*(?:BASIC|STAGE\\s?[12Il])\\b[\\s:.-]*")
        val HIT_POINTS = Regex("(?:\\s*\\bHP\\s?[0-9]{1,3}|\\s[0-9]{2,3}\\s?HP\\b).*$")
        val EVOLVES = Regex("evolves\\s+from", RegexOption.IGNORE_CASE)

        val ILLUS = Fold.fold("illus")
        val DISNEY = Fold.fold("disney")
        val WIZARDS = Fold.fold("wizards of the coast")
        val COPYRIGHT_WORDS = listOf("wizards", "nintendo", "disney", "pokemon", "rights reserved").map(Fold::fold)
        val POKEMON_WORDS = listOf(
            "weakness", "resistance", "retreat", "nintendo", "creatures", "game freak", "gamefreak", "pokemon", "evolves from",
        ).map(Fold::fold)
    }
}
