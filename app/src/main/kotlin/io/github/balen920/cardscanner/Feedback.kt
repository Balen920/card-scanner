package io.github.balen920.cardscanner

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.VibrationEffect
import android.os.Vibrator
import io.github.balen920.cardscanner.data.Prefs

/** Sounds and buzzes, so that nobody has to look at the screen. */
class Feedback(context: Context, private val prefs: Prefs) : AutoCloseable {

    /** [buzz] alternates between pause and vibration, in milliseconds. */
    enum class Kind(val sound: Int, val buzz: LongArray) {
        /** The card was taken, so the next one can follow. */
        ADDED(R.raw.added, longArrayOf(0, 35)),

        /** A card is worth pulling out. */
        VALUABLE(R.raw.valuable, longArrayOf(0, 45, 60, 45, 60, 90)),
    }

    // Played as media, so that the volume keys change it.
    private val pool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
    private val sounds = Kind.entries.associateWith { pool.load(context, it.sound, 1) }
    private val vibrator = context.getSystemService(Vibrator::class.java)

    fun give(kind: Kind) {
        if (prefs.sounds) pool.play(sounds.getValue(kind), 1f, 1f, 1, 0, 1f)
        if (prefs.vibration) vibrator?.vibrate(VibrationEffect.createWaveform(kind.buzz, -1))
    }

    override fun close() = pool.release()
}
