package app.nook.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Plain downloads from the free services Nook uses. */
internal object Web {
    class HttpError(val code: Int) : IOException("HTTP $code")

    fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

    @Throws(IOException::class)
    suspend fun text(url: String): String = bytes(url, 2_000_000).decodeToString()

    @Throws(IOException::class)
    suspend fun bytes(url: String, limit: Int): ByteArray = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as? HttpURLConnection ?: throw IOException("Not a web address")
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            // The lyrics and radio services ask callers to say what they are.
            connection.setRequestProperty("User-Agent", "Nook smart display")
            if (connection.responseCode != 200) throw HttpError(connection.responseCode)
            connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > limit) throw IOException("Too big")
                }
                out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }
}
