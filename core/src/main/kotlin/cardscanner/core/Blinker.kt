package cardscanner.core

/**
 * Decides when to blink the phone's light, for cards that only their shine can tell apart: once per
 * card, when it is left lying anyway, and no longer than necessary. Nobody should have to wait for it.
 *
 * Not safe for use from several threads, except where noted.
 */
class Blinker {
    /** The card for which the light should be switched over now, or null. */
    var card: Long? = null
        private set

    @Volatile private var asked = 0L
    @Volatile private var known = 0L
    private var last = 0L
    private var since = 0L
    private var seen = 0
    private var seenAt = 0L

    /** Asks for a look at this card in other light. May be called from any thread. */
    fun ask(card: Long) {
        asked = card
    }

    /** No more looks at this card are needed. May be called from any thread. */
    fun enough(card: Long) {
        known = card
    }

    /**
     * Call this for every camera picture. [resting] is the card that has been left lying, or null.
     * Returns the card when this picture should show it in other light.
     */
    fun onPicture(time: Long, resting: Long?): Long? {
        if (card == null) {
            if (resting == null || resting != asked || resting <= last || resting == known) return null
            card = resting
            last = resting
            since = time
            seenAt = time
            seen = 0
        } else if (resting != last || known == last || seen == MOST || time - since !in 0..LONGEST) {
            card = null
        } else if (time - seenAt >= EVERY) {
            seenAt = time
            seen++
            return card
        }
        return null
    }

    private companion object {
        // In milliseconds. The light needs a moment to come on, and the camera one to get used to it.
        const val EVERY = 60
        const val LONGEST = 600
        const val MOST = 6
    }
}
