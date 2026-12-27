package org.beachsync.proto

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The listener's identity (docs/keys.md): one 32-byte seed, from which the engine works out the key other listeners know this phone by, and so its name.
 * It's made the first time the engine needs it, or by the wizard (ui/IdentityWizard.kt), and kept encrypted ([IdentitySecret]).
 */
object Identity {
    /** A new identity that isn't in use yet: the wizard shows its name first. */
    class Made internal constructor(internal val secret: String, val key: String, val nym: String, val used: List<Pair<String, Int>>, val dropped: List<String>)

    /** This phone's public key and name, or null before there is one. */
    var key by mutableStateOf<String?>(null)
        private set
    var nym by mutableStateOf<String?>(null)
        private set
    /** The name this phone's key had before people got their own kind of name (27 Dec 2026, docs/nym.md): colour, fruit, animal. */
    private var old by mutableStateOf<String?>(null)
    val was get() = PearsEngine.view?.was ?: old
    /** The listener said that they wrote the 24 words of this identity down. */
    var backedUp by mutableStateOf(false)
        private set
    /** The name for a screen that has room for one line. */
    val shown get() = PearsEngine.view?.nym?.ifEmpty { null } ?: nym ?: "NO NAME YET"

    private const val TAG = "Brocast"
    private const val KIND = "listener"
    private fun plain(ctx: Context) = File(ctx.filesDir, "mesh-identity.seed")   // as versions before BL-031 kept it, and where the Keystore fails
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("identity", Context.MODE_PRIVATE)

    // A move to a new app id (MoveOut.kt, MoveIn.kt) from or to a phone whose Keystore doesn't work. The next start seals it if it can.
    fun unsealed(ctx: Context): String? = runCatching { plain(ctx).readBytes() }.getOrNull()?.takeIf { it.size == 32 }?.let { Entropy.hex(it) }
    fun keepUnsealed(ctx: Context, secret: String) { plain(ctx).writeBytes(ByteArray(32) { secret.substring(it * 2, it * 2 + 2).toInt(16).toByte() }) }
    fun forgetUnsealed(ctx: Context) { plain(ctx).delete() }
    private fun json(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }

    /** What the screens show, from the files, without the secret. Cheap. */
    fun load(ctx: Context) { if (key == null) IdentitySecret.keyIn(ctx)?.let { show(ctx, it, null) } }

    private fun show(ctx: Context, k: String, name: String?) {
        key = k
        nym = name ?: StationHistory.person(ctx, k)
        old = StationHistory.nym(ctx, k)
        backedUp = prefs(ctx).getString("backedUp", null) == k
    }

    /**
     * The seed for the engine that is starting, given to [go]: the one kept here, moved out of the plain file if it still is in one, or a new one. [ask] is a
     * request to that engine (op, body, answer). Not on the main thread. Never log what passes here.
     */
    internal fun forStart(ctx: Context, ask: (String, JSONObject, (JSONObject) -> Unit) -> Unit, go: (String) -> Unit) {
        val old = plain(ctx)
        val sealed = IdentitySecret.load(ctx)
        if (sealed != null) { old.delete(); prefs(ctx).edit().remove("unopened").apply(); show(ctx, sealed.second, null); go(sealed.first); return }
        val b = runCatching { old.readBytes() }.getOrNull()?.takeIf { it.size == 32 }
        val lost = b == null && IdentitySecret.exists(ctx)
        // It's there but doesn't open. That may pass, so only at the third app start in a row is it given up: until then this phone goes by a name for the day.
        if (lost && !counted) { counted = true; prefs(ctx).edit().putInt("unopened", prefs(ctx).getInt("unopened", 0) + 1).apply() }
        val wait = lost && prefs(ctx).getInt("unopened", 0) < 3
        ask(if (b != null) "key" else "new", if (b != null) json("secret" to Entropy.hex(b), "kind" to KIND) else json("sources" to Entropy.machine(), "kind" to KIND)) { j ->
            // The wizard may have kept one of its own by the time the engine answers: then that is the one.
            val now = if (lost) null else IdentitySecret.load(ctx)
            if (now == null && !wait) runCatching { keep(ctx, j) }.onFailure { Log.w(TAG, "Identity: not kept: ${it.javaClass.simpleName}") }
            if (lost) PearsEngine.note(
                (if (wait) "This phone goes by another name for now: " else "This phone has a new name: ") + j.optString("nym"),
                if (wait) "The Keystore didn't open this phone's identity. It's tried again at the next app start." else "The Keystore can't open the old identity any more. Its 24 words bring it back, in Settings, Your name.",
            )
            go(now?.first ?: j.getString("secret"))
        }
    }
    @Volatile private var counted = false

    private fun keep(ctx: Context, j: JSONObject) {
        val secret = j.getString("secret")
        try { IdentitySecret.save(ctx, secret, j.getString("key")); plain(ctx).delete() } catch (e: Exception) {
            // A phone whose Keystore doesn't work still gets to keep its name.
            Log.w(TAG, "Identity: kept without the Keystore: ${e.javaClass.simpleName}")
            val tmp = File(ctx.filesDir, "mesh-identity.tmp")
            tmp.writeBytes(ByteArray(32) { secret.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
            check(tmp.renameTo(plain(ctx))) { "the identity could not be kept" }
            IdentitySecret.forget(ctx)   // last: until then the one before is still there
        }
        show(ctx, j.getString("key"), j.optString("nym").ifEmpty { null })
    }

    /** Mixes a new identity from [sources], for the wizard. [before] is what it mixed last, so that another go has all of that too. Throws Rpc.RpcException. */
    suspend fun mix(ctx: Context, sources: JSONArray, before: Made? = null): Made = withContext(Dispatchers.IO) {
        if (before != null) { val m = Entropy.machine(); for (i in 0 until m.length()) sources.put(m.get(i)); sources.put(Entropy.source("last-mix", before.secret)) }
        val j = PearsEngine.mine(ctx, "new", json("sources" to sources, "kind" to KIND))
        val r = j.optJSONObject("report") ?: JSONObject()
        fun list(name: String) = r.optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
        Made(j.getString("secret"), j.getString("key"), j.getString("nym"), list("used").map { it.getString("name") to it.getInt("bytes") }, list("dropped").map { it.getString("name") })
    }

    /** From now on this phone is [m]. The engine starts again with it; the music goes on. */
    suspend fun use(ctx: Context, m: Made) = withContext(Dispatchers.IO) { take(ctx, json("secret" to m.secret, "key" to m.key, "nym" to m.nym)) }

    /** The identity of 24 words from another phone, or from before. Throws Rpc.RpcException with code WORDS or WORDS_OTHER. */
    suspend fun restore(ctx: Context, words: String) = withContext(Dispatchers.IO) {
        val j = PearsEngine.mine(ctx, "secret", json("words" to words, "kind" to KIND))
        take(ctx, j)
        wroteDown(ctx)
    }

    private fun take(ctx: Context, j: JSONObject) {
        val same = j.getString("key") == key
        keep(ctx, j)
        if (!same) PearsEngine.newIdentity()
    }

    /** The 24 words, for the backup page only. Not kept anywhere. */
    suspend fun words(ctx: Context): List<String> = withContext(Dispatchers.IO) {
        val secret = IdentitySecret.load(ctx)?.first ?: plain(ctx).takeIf { it.exists() }?.let { Entropy.hex(it.readBytes()) } ?: throw Rpc.RpcException("LOST", "no identity that can be opened")
        PearsEngine.mine(ctx, "words", json("secret" to secret, "kind" to KIND)).getJSONArray("words").let { a -> (0 until a.length()).map { a.getString(it) } }
    }

    fun wroteDown(ctx: Context) { val k = key ?: return; prefs(ctx).edit().putString("backedUp", k).apply(); backedUp = true }
}
