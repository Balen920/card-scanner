package io.github.balen920.cardscanner.data

import android.content.Context
import cardscanner.core.Catalog
import cardscanner.core.CatalogFormatException
import io.github.balen920.cardscanner.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The card and price file on this phone. A new one is downloaded beside the old one and takes its
 * place only after it has been checked and read completely, so a bad download changes nothing.
 */
class CardList(
    context: Context,
    private val prefs: Prefs,
    /** Outlives the screens, so that closing one doesn't interrupt an update. */
    private val scope: CoroutineScope,
    private val onNewPrices: suspend (Catalog) -> Unit,
) {

    data class State(
        val catalog: Catalog? = null,
        /** The file is being read from storage. */
        val loading: Boolean = true,
        /** From 0 to 1 while downloading, otherwise null. */
        val progress: Float? = null,
        val problem: String? = null,
    )

    private val current = MutableStateFlow(State())
    val state: StateFlow<State> = current.asStateFlow()

    private val file = File(context.noBackupFilesDir, "cards.tsv.gz")
    private val part = File(context.noBackupFilesDir, "cards.part")
    private val busy = Mutex()

    /** Reads the file that is already on the phone, if there is one. */
    suspend fun load(): Unit = busy.withLock {
        withContext(Dispatchers.IO) {
            val catalog = try {
                if (file.exists()) file.inputStream().use(Catalog::read) else null
            } catch (_: CatalogFormatException) {
                file.delete()
                null
            }
            current.update { it.copy(catalog = catalog, loading = false) }
        }
    }

    /** Gets today's file when the last look was a while ago. Returns false when that didn't work. */
    suspend fun updateIfOld(): Boolean =
        if (current.value.catalog != null && System.currentTimeMillis() - prefs.checkedAt < FRESH_FOR) true else update()

    /** For buttons: starts an update that goes on when the screen is closed. */
    fun startUpdate() {
        scope.launch { update() }
    }

    /** Gets the newest file unless this phone already has it. Returns false when that didn't work. */
    suspend fun update(): Boolean = busy.withLock {
        withContext(Dispatchers.IO) {
            current.update { it.copy(progress = 0f, problem = null) }
            var problem: String? = null
            try {
                fetch()
                prefs.checkedAt = System.currentTimeMillis()
            } catch (_: MissingException) {
                problem = "The card list isn't ready yet. Try again in a few minutes."
            } catch (_: OutdatedAppException) {
                problem = "Today's card list needs a newer version of this app."
            } catch (_: CatalogFormatException) {
                problem = "The card list didn't arrive complete. Try again in a few minutes."
            } catch (_: JSONException) {
                problem = "The card list can't be read right now. Try again later."
            } catch (_: IOException) {
                problem = "The card list couldn't be downloaded. Check the connection and try again."
            } finally {
                part.delete()
                current.update { it.copy(progress = null, problem = problem) }
            }
            problem == null
        }
    }

    private suspend fun fetch() {
        val manifest = JSONObject(open("catalog.json").inputStream.use { it.readBytes().decodeToString() })
        if (manifest.getInt("format") != Catalog.FORMAT) throw OutdatedAppException()
        if (current.value.catalog?.builtAt == manifest.getString("built")) return

        download("catalog.tsv.gz", manifest.getLong("bytes"), manifest.getString("sha256"))
        val catalog = part.inputStream().use(Catalog::read)
        if (!part.renameTo(file)) throw IOException("Can't store the card list")
        current.update { it.copy(catalog = catalog) }
        onNewPrices(catalog)
    }

    private fun download(name: String, bytes: Long, sha256: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        var received = 0L
        open(name).inputStream.use { input ->
            part.outputStream().use { output ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    received += count
                    current.update { it.copy(progress = (received.toFloat() / bytes).coerceAtMost(1f)) }
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (received != bytes || actual != sha256) throw CatalogFormatException("Checksum doesn't match")
    }

    private fun open(name: String): HttpURLConnection {
        val connection = URL("${BuildConfig.CARD_DATA_URL}/$name").openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("User-Agent", "CardScanner/${BuildConfig.VERSION_NAME}")
        connection.setRequestProperty("Accept-Encoding", "identity") // as it is stored, or the checksum won't fit
        when (val code = connection.responseCode) {
            HttpURLConnection.HTTP_OK -> return connection
            HttpURLConnection.HTTP_NOT_FOUND -> throw MissingException() // GitHub hasn't built the first one yet
            else -> throw IOException("HTTP $code")
        }
    }

    private class MissingException : Exception()
    private class OutdatedAppException : Exception()

    private companion object {
        const val FRESH_FOR = 20 * 60 * 60 * 1000L
    }
}
