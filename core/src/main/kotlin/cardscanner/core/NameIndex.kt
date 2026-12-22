package cardscanner.core

/**
 * Finds card names in text that may contain misread letters and extra characters.
 *
 * Every name is indexed by its three-letter pieces. A search collects the names that
 * share enough pieces with the text, then scores each by how well it lines up with
 * some stretch of the text.
 */
internal class NameIndex(private val keys: List<Key>) {

    /** One spelling a card can be found by. [alias] marks a short form, which counts slightly less. */
    class Key(val folded: String, val name: CardName, val alias: Boolean)

    class Hit(val key: Key, val score: Float)

    private val pieceCount = IntArray(keys.size)
    private val start = IntArray(PIECES + 1)
    private val postings: IntArray

    // Scratch space for searches; guarded by synchronized(this).
    private val shared = IntArray(keys.size)
    private val touched = IntArray(keys.size)
    private val seen = IntArray(PIECES)
    private var search = 0
    private var previous = IntArray(MAX_LINE + 1)
    private var current = IntArray(MAX_LINE + 1)
    private var previousStart = IntArray(MAX_LINE + 1)
    private var currentStart = IntArray(MAX_LINE + 1)

    init {
        val stamp = IntArray(PIECES) { -1 }
        keys.forEachIndexed { index, key ->
            forEachPiece(key.folded) { piece ->
                if (stamp[piece] != index) {
                    stamp[piece] = index
                    pieceCount[index]++
                    start[piece + 1]++
                }
            }
        }
        for (piece in 0 until PIECES) start[piece + 1] += start[piece]
        postings = IntArray(start[PIECES])
        val fill = start.copyOf(PIECES)
        stamp.fill(-1)
        keys.forEachIndexed { index, key ->
            forEachPiece(key.folded) { piece ->
                if (stamp[piece] != index) {
                    stamp[piece] = index
                    postings[fill[piece]++] = index
                }
            }
        }
    }

    /** The best matches for one line of text, best first, one per card name. */
    fun find(line: String, limit: Int): List<Hit> = synchronized(this) {
        val text = Fold.fold(line).take(MAX_LINE).trimEnd()
        if (text.isEmpty()) return emptyList()

        search++
        var touchedCount = 0
        forEachPiece(text) { piece ->
            if (seen[piece] != search) {
                seen[piece] = search
                for (i in start[piece] until start[piece + 1]) {
                    val key = postings[i]
                    if (shared[key]++ == 0) touched[touchedCount++] = key
                }
            }
        }
        val likely = ArrayList<Int>()
        for (i in 0 until touchedCount) {
            val key = touched[i]
            if (shared[key] >= MIN_SHARED * pieceCount[key]) likely += key
        }
        // A name that explains most of the text goes ahead of the many that explain one word of it.
        val promising = likely.sortedByDescending {
            shared[it].toFloat() / pieceCount[it] * (0.4f + 0.6f * filled(keys[it].folded.length, text.length))
        }.take(CANDIDATES)
        for (i in 0 until touchedCount) shared[touched[i]] = 0

        val best = LinkedHashMap<CardName, Hit>()
        for (index in promising) {
            val key = keys[index]
            val score = lineUp(key.folded, text) * (if (key.alias) aliasWeight(key.name.game) else 1f)
            val known = best[key.name]
            if (score > 0f && (known == null || score > known.score)) best[key.name] = Hit(key, score)
        }
        best.values.sortedByDescending { it.score }.take(limit)
    }

    /** How well one particular card name fits a line of text. */
    fun score(name: CardName, line: String): Float = synchronized(this) {
        val text = Fold.fold(line).take(MAX_LINE).trimEnd()
        if (text.isEmpty()) return 0f
        val short = name.aliases.maxOfOrNull { lineUp(Fold.fold(it), text) } ?: 0f
        maxOf(lineUp(Fold.fold(name.display), text), short * aliasWeight(name.game))
    }

    /**
     * How well a line of text fits as part of a card name: "Mewtwo" is one whole word of "Team
     * Rocket's Mewtwo ex". That alone says little, so it is only for names the number points at.
     */
    fun partOf(name: CardName, line: String): Float = synchronized(this) {
        val text = Fold.fold(line).take(MAX_LINE).trimEnd()
        if (text.length < 4) 0f else lineUp(text, Fold.fold(name.display).take(MAX_LINE), partly = true)
    }

    /**
     * What a match on part of a name is worth. "Mickey Mouse" alone could be any of forty Lorcana
     * cards, so there it stays below what is needed to add a card without a number.
     */
    private fun aliasWeight(game: Game) = if (game == Game.LORCANA) 0.78f else 0.97f

    /** Names that start with, or contain, what someone typed. */
    fun startingWith(query: String): Sequence<Pair<Int, Key>> {
        val text = Fold.fold(query)
        if (text.isEmpty()) return emptySequence()
        return keys.asSequence().mapNotNull { key ->
            val rank = when {
                key.folded.startsWith(text) -> 0
                key.folded.contains(" $text") -> 1
                text.length > 2 && key.folded.contains(text) -> 2
                else -> return@mapNotNull null
            }
            rank * 2 + (if (key.alias) 1 else 0) to key
        }
    }

    /**
     * 1 when [name] appears in [text] unchanged and fills it; lower for every wrong letter,
     * for text left over around it (unless [partly]), and for starting or stopping in the middle of a word.
     */
    private fun lineUp(name: String, text: String, partly: Boolean = false): Float {
        val n = text.length
        for (j in 0..n) {
            previous[j] = 0
            previousStart[j] = j
        }
        for (i in 1..name.length) {
            current[0] = i
            currentStart[0] = 0
            for (j in 1..n) {
                val replace = previous[j - 1] + (if (name[i - 1] == text[j - 1]) 0 else 1)
                val drop = previous[j] + 1
                val extra = current[j - 1] + 1
                if (replace <= drop && replace <= extra) {
                    current[j] = replace
                    currentStart[j] = previousStart[j - 1]
                } else if (drop <= extra) {
                    current[j] = drop
                    currentStart[j] = previousStart[j]
                } else {
                    current[j] = extra
                    currentStart[j] = currentStart[j - 1]
                }
            }
            previous = current.also { current = previous }
            previousStart = currentStart.also { currentStart = previousStart }
        }
        var best = 0f
        for (end in 1..n) {
            val begin = previousStart[end]
            if (end <= begin || previous[end] >= name.length) continue
            val cuts = (if (begin > 0 && text[begin - 1] != ' ' && text[begin] != ' ') 1 else 0) +
                (if (end < n && text[end] != ' ' && text[end - 1] != ' ') 1 else 0)
            val right = 1f - (previous[end] + cuts).toFloat() / name.length
            val covered = end - begin
            val fill = if (partly) {
                1f
            } else if (cuts == 0) {
                0.4f + 0.6f * filled(covered, n) - LEFTOVER_COST * minOf(n - covered, LEFTOVER)
            } else {
                0.4f + 0.6f * covered / n
            }
            best = maxOf(best, right * fill)
        }
        return best
    }

    /** The share of a text that a name accounts for, forgiving a few stray characters. */
    private fun filled(name: Int, text: Int) = minOf(1f, (name + LEFTOVER).toFloat() / text)

    private inline fun forEachPiece(text: String, action: (Int) -> Unit) {
        var a = 0
        var b = 0
        for (i in 0..text.length) {
            val c = if (i < text.length) letter(text[i]) else 0
            if (i > 0) action((a * LETTERS + b) * LETTERS + c)
            a = if (i == 0) 0 else b
            b = c
        }
    }

    private fun letter(c: Char): Int = when (c) {
        ' ' -> 0
        in 'a'..'z' -> c - 'a' + 1
        in '0'..'9' -> c - '0' + 27
        else -> 37
    }

    private companion object {
        const val LETTERS = 38
        const val PIECES = LETTERS * LETTERS * LETTERS
        const val MAX_LINE = 60
        const val CANDIDATES = 24
        const val MIN_SHARED = 0.34f // share of a name's pieces that must be present
        const val LEFTOVER = 3       // stray characters around a name that cost little, like a mana cost
        const val LEFTOVER_COST = 0.03f // each; enough to prefer "Heatran V" over "Heatran" when the V was read
    }
}
