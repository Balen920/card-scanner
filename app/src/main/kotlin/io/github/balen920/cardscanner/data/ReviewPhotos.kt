package io.github.balen920.cardscanner.data

import android.content.Context
import android.graphics.Bitmap
import cardscanner.core.CardFrame
import cardscanner.core.Picture
import java.io.File
import java.io.IOException

/** The pictures of cards on the review pile. They stay on this phone, and only until nobody needs them anymore. */
class ReviewPhotos(context: Context) {
    private val folder = File(context.noBackupFilesDir, "review")

    fun file(name: String) = File(folder, name)

    /** Stores a small, straight photo of a card. Returns false when that isn't possible. */
    fun save(name: String, picture: Picture, card: CardFrame): Boolean {
        val bitmap = Bitmap.createBitmap(picture.straightened(card, WIDTH, HEIGHT), WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        return try {
            folder.mkdirs()
            file(name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        } catch (_: IOException) {
            false
        } finally {
            bitmap.recycle()
        }
    }

    /** Deletes all others. For when no card is being scanned. */
    fun keepOnly(needed: Set<String>) {
        folder.listFiles()?.forEach { if (it.name !in needed) it.delete() }
    }

    private companion object {
        const val WIDTH = 630 // ten pixels a millimeter, enough to read the small print
        const val HEIGHT = 880
    }
}
