package io.github.balen920.cardscanner.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Settings that are kept between sessions. */
class Prefs(context: Context) {
    private val saved = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private var alert by mutableStateOf(saved.getInt("alertCents", 200))
    private var sound by mutableStateOf(saved.getBoolean("sounds", true))
    private var buzz by mutableStateOf(saved.getBoolean("vibration", true))
    private var lens by mutableStateOf(saved.getFloat("zoom", 2f))
    private var lamp by mutableStateOf(saved.getBoolean("light", false))
    private var flash by mutableStateOf(saved.getBoolean("blink", true))
    private var numbers by mutableStateOf(saved.getBoolean("measurements", false))

    /** Cards at or above this price get their own sound and color. */
    var alertCents: Int
        get() = alert
        set(value) {
            alert = value
            saved.edit().putInt("alertCents", value).apply()
        }

    var sounds: Boolean
        get() = sound
        set(value) {
            sound = value
            saved.edit().putBoolean("sounds", value).apply()
        }

    var vibration: Boolean
        get() = buzz
        set(value) {
            buzz = value
            saved.edit().putBoolean("vibration", value).apply()
        }

    /**
     * Without zoom a card only fills the outline from about 8 cm away, which is too close for many
     * phones to focus, and leaves no room for a hand. Twice the zoom doubles that distance.
     */
    var zoom: Float
        get() = lens
        set(value) {
            lens = value
            saved.edit().putFloat("zoom", value).apply()
        }

    /** Whether the phone's light stays on while scanning. */
    var light: Boolean
        get() = lamp
        set(value) {
            lamp = value
            saved.edit().putBoolean("light", value).apply()
        }

    /** Whether the phone's light may blink to tell foil from ordinary cards. */
    var blink: Boolean
        get() = flash
        set(value) {
            flash = value
            saved.edit().putBoolean("blink", value).apply()
        }

    /** Whether to show what the camera measured, for finding out why it guesses wrong. */
    var measurements: Boolean
        get() = numbers
        set(value) {
            numbers = value
            saved.edit().putBoolean("measurements", value).apply()
        }

    /** When a newer card file was last looked for, in milliseconds since 1970. */
    var checkedAt: Long
        get() = saved.getLong("checkedAt", 0)
        set(value) = saved.edit().putLong("checkedAt", value).apply()
}
