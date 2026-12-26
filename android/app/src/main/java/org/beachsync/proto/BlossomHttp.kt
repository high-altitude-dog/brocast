package org.beachsync.proto

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Blossom on the listener's side (handoff-73 §9): the engine's HTTPS requests to a station's Blossom servers, done here with the platform's
 * own HTTPS client (no Google Play services, no extra library), because the worklet has no HTTPS stack. The engine sends
 * { url, method, timeoutMs, maxBytes }; the answer is a u32 LE header length, the header JSON { status, headers }, then the body.
 *
 * Only GET and HEAD, only https, never any auth header or cookie, User-Agent "Brocast". Refused in Privacy mode and with "Use Blossom
 * servers" off, whatever the engine asks. The engine checks every byte (SHA-256 against the signed catalog, then Hypercore against the
 * station's signature); this side only fetches. Server addresses come from the signed catalog, never from the app.
 */
object BlossomHttp {
    private const val PREFS = "blossom"
    private const val KEY_ON = "use"
    private const val MAX_BYTES = 32 * 1024 * 1024

    /** Settings › Data and sharing › Use Blossom servers: on by default (h73 §9). */
    fun useServers(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)

    fun setUseServers(ctx: Context, on: Boolean) { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply() }

    class Refused(message: String, val code: String) : Exception(message)

    /** One request for the engine. Throws [Refused] for anything this side won't do, IOException for the network. Runs off the main thread. */
    fun request(body: ByteArray, allowed: Boolean): ByteArray {
        if (!allowed) throw Refused("Blossom is off on this phone", "OFF")
        val j = JSONObject(String(body, Charsets.UTF_8))
        val url = j.optString("url")
        val method = j.optString("method", "GET")
        if (!url.startsWith("https://", ignoreCase = true)) throw Refused("only https", "NOT_HTTPS")
        if (method != "GET" && method != "HEAD") throw Refused("only GET or HEAD", "BAD_METHOD")
        val timeout = j.optInt("timeoutMs", 20_000).coerceIn(1_000, 120_000)
        val maxBytes = j.optInt("maxBytes", MAX_BYTES).coerceIn(0, MAX_BYTES)
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = timeout
            c.readTimeout = timeout
            c.instanceFollowRedirects = true   // HttpURLConnection never follows https → http
            c.useCaches = false
            c.setRequestProperty("User-Agent", "Brocast")
            c.setRequestProperty("Accept-Encoding", "identity")
            val status = c.responseCode
            if (!c.url.protocol.equals("https", ignoreCase = true)) throw Refused("redirected off https", "NOT_HTTPS")
            val headers = JSONObject()
            c.getHeaderField("Content-Length")?.let { headers.put("content-length", it) }
            c.getHeaderField("X-Reason")?.let { headers.put("x-reason", it.take(200)) }
            val out = ByteArrayOutputStream()
            if (method == "GET") {
                val stream = if (status in 200..299) c.inputStream else c.errorStream
                stream?.use { s ->
                    val buf = ByteArray(64 * 1024)
                    val cap = if (status in 200..299) maxBytes else 200   // a refusal's reason: the start of its body only
                    while (true) {
                        val n = s.read(buf)
                        if (n < 0) break
                        if (out.size() + n > cap) { if (status in 200..299) throw Refused("over $maxBytes bytes", "TOO_BIG"); out.write(buf, 0, cap - out.size()); break }
                        out.write(buf, 0, n)
                    }
                }
            }
            val head = JSONObject().put("status", status).put("headers", headers).toString().toByteArray(Charsets.UTF_8)
            val n = head.size
            return byteArrayOf(n.toByte(), (n shr 8).toByte(), (n shr 16).toByte(), (n shr 24).toByte()) + head + out.toByteArray()
        } finally {
            c.disconnect()
        }
    }
}
