package org.beachsync.proto

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/**
 * Randomness for a new key (docs/keys.md): the phone's own generators, and for the wizard every sensor it has. The engine mixes them all with a draw of its
 * own (pears/engine/entropy.js), so none of these can make a key weaker, and none is ever stored, logged or sent.
 */
object Entropy {
    /** The two generators that are always used, enough on their own: for a key made without the wizard. */
    fun machine(): JSONArray = JSONArray().put(source("host-csprng", hex(csprng()))).apply { hardware()?.let { put(source("keystore-hmac", hex(it.first))) } }

    fun source(id: String, hex: String): JSONObject = JSONObject().put("name", id).put("hex", hex)
    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }.also { b.fill(0) }

    fun csprng() = ByteArray(64).also { SecureRandom().nextBytes(it) }

    /**
     * 64 bytes that hang on the secure hardware's own random generator: HMAC-SHA256 of two random numbers under a key made inside it for this alone, and
     * deleted after. (StrongBox, the separate chip some phones have, does SHA-256 only.) With where the key was, or null if the phone's Keystore won't.
     */
    fun hardware(): Pair<ByteArray, String>? {
        for (strong in listOf(true, false)) try {
            val spec = KeyGenParameterSpec.Builder(ONCE, KeyProperties.PURPOSE_SIGN).setIsStrongBoxBacked(strong).build()
            val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").apply { init(spec) }.generateKey()
            val out = (0..1).map { Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(ByteArray(32).also { SecureRandom().nextBytes(it) }) }.reduce { a, b -> a + b }
            val level = runCatching { (SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key as SecretKey, KeyInfo::class.java) as KeyInfo).securityLevel }.getOrNull()
            return out to when (level) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> "StrongBox"
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "secure part of the processor"
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> "software"
                else -> "Keystore"
            }
        } catch (e: Exception) { Log.i("BeachSync", "Identity: no ${if (strong) "StrongBox" else "Keystore"} key: ${e.javaClass.simpleName}") } finally {
            runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ONCE) }
        }
        return null
    }

    /** How long a short piece of work takes, over and over: the lowest byte of each time. */
    fun jitter(n: Int = 4096): ByteArray {
        val out = ByteArray(n)
        var x = System.nanoTime()
        var last = x
        for (i in 0 until n) {
            repeat(40 + (x and 31).toInt()) { x = x * 6364136223846793005L + 1442695040888963407L }
            val t = System.nanoTime()
            val d = t - last
            out[i] = (d xor (d shr 8) xor (x ushr 63)).toByte()
            last = t
        }
        return out
    }

    private const val ONCE = "seed-mix"
}

/**
 * The wizard's gathering: starts while its first page is read. Everything runs on one thread at background priority, for 3 s, and never on the audio
 * thread. [rows] is what the screen shows: names and sizes only.
 */
class Gatherer(ctx: Context) {
    enum class Is { GATHERING, USED, DROPPED, OFF }
    enum class Group { MACHINE, SENSOR, OTHER }
    data class Row(val id: String, val name: String, val group: Group, val bytes: Int, val state: Is, val why: String? = null)

    private class Src(val id: String, @Volatile var name: String, val group: Group, val noise: Noise = Noise()) { @Volatile var done = false; @Volatile var off: String? = null }

    private val app = ctx.applicationContext
    private val sm = app.getSystemService(SensorManager::class.java)
    private val thread = HandlerThread("seed-noise", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
    private val handler = Handler(thread.looper)
    private val csprng = Src("host-csprng", "Android's secure generator", Group.MACHINE)
    private val hardware = Src("keystore-hmac", "Secure hardware", Group.MACHINE)
    private val cpu = Src("cpu-jitter", "Processor timing jitter", Group.MACHINE)
    private val battery = Src("battery-noise", "Battery current", Group.OTHER)
    private val touch = Src("touch-jitter", "Your scribble", Group.OTHER)
    private val motion = Src("motion-noise", "Your movements", Group.OTHER)
    private val sensors: List<Pair<Sensor, Src>> = sm.getSensorList(Sensor.TYPE_ALL)
        // One of each kind. Not those of the maker's own, which nothing documents, nor those that fire once.
        .filter { it.type < Sensor.TYPE_DEVICE_PRIVATE_BASE && it.reportingMode != Sensor.REPORTING_MODE_ONE_SHOT }
        .sortedBy { it.isWakeUpSensor }.distinctBy { it.type }.sortedBy { it.type }.map { it to Src(idOf(it), nameOf(it), Group.SENSOR) }
    @Volatile private var extras = listOf<Src>()
    @Volatile private var ended = false
    private val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) { sensors.firstOrNull { it.first === e.sensor || it.first.type == e.sensor.type }?.second?.takeIf { !it.done }?.noise?.add(e.values, e.timestamp) }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }
    private val mover = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) { motion.noise.add(e.values, e.timestamp) }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    init {
        handler.post {
            csprng.noise.add(Entropy.csprng()); csprng.done = true
            Entropy.hardware()?.let { (b, where) -> hardware.noise.add(b); hardware.name = "Secure hardware ($where)" } ?: run { hardware.off = "not on this phone" }
            hardware.done = true
            cpu.noise.add(Entropy.jitter()); cpu.done = true
            for ((s, src) in sensors) if (!runCatching { sm.registerListener(listener, s, RATE_US, handler) }.getOrDefault(false)) { src.off = "not used: needs a permission"; src.done = true }
            handler.postDelayed({
                sm.unregisterListener(listener)
                sensors.forEach { it.second.done = true }
            }, SENSOR_MS)
            readBattery(150)
        }
    }

    private fun readBattery(left: Int) {
        if (left == 0 || ended) { battery.done = true; return }
        val i = runCatching { app.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }.getOrDefault(Int.MIN_VALUE)
        battery.noise.add(floatArrayOf(i.toFloat()), System.nanoTime())
        handler.postDelayed({ readBattery(left - 1) }, 15)
    }

    /** Every source, in the order of the screen. The engine's own draw is always there. */
    fun rows(): List<Row> = listOf(Row("engine-os", "The engine's own generator", Group.MACHINE, 32, Is.USED)) + all().map { s ->
        val why = s.off ?: if (s.done) s.noise.fault() else null
        Row(s.id, s.name, s.group, s.noise.size, if (!s.done) Is.GATHERING else if (s.off != null) Is.OFF else if (why != null) Is.DROPPED else Is.USED, why)
    }

    private fun all() = listOf(csprng, hardware, cpu) + sensors.map { it.second } + battery + extras

    /** A finger on the pad. Main thread. */
    fun touched(x: Float, y: Float, pressure: Float, tMs: Long) { val now = System.nanoTime(); handler.post { touch.noise.add(floatArrayOf(x, y, pressure, tMs.toInt().toFloat()), now) } }
    val touchBytes get() = touch.noise.size
    val motionBytes get() = motion.noise.size

    /** Move the phone: the motion sensors again, for as long as it's [on]. */
    fun move(on: Boolean) {
        handler.post {
            sm.unregisterListener(mover)
            if (on && !ended) for (t in listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE)) sm.getDefaultSensor(t)?.let { runCatching { sm.registerListener(mover, it, RATE_US, handler) } }
        }
    }

    /** Asked for in the wizard and allowed: 1 s of the microphone, unless [playing] (opening it can change how the music comes out), and one picture. */
    fun listenAndLook(playing: Boolean, picture: ByteArray?) {
        val mic = Src("mic-noise", "Microphone, 1 s", Group.OTHER)
        val cam = Src("camera-dark", "Camera", Group.OTHER)
        extras = listOf(mic, cam)
        if (picture == null) cam.off = "not used" else cam.noise.add(picture)
        cam.done = true
        if (playing || app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { mic.off = if (playing) "not used: music is playing" else "not used"; mic.done = true; return }
        handler.post { runCatching { hearRoom(mic.noise) }.onFailure { Log.w("BeachSync", "Identity: no microphone: ${it.javaClass.simpleName}") }; mic.done = true }
    }

    @SuppressLint("MissingPermission")
    private fun hearRoom(into: Noise) {
        val min = AudioRecord.getMinBufferSize(48_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, 48_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 96_000))
        try {
            val b = ByteArray(96_000)
            rec.startRecording()
            var n = 0
            while (n < b.size && !ended) { val r = rec.read(b, n, minOf(9_600, b.size - n)); if (r <= 0) break; n += r }
            rec.stop()
            into.add(lowBits(b, 4, 16_384, 2))   // the lower byte of each sample, and of that the lower half
            b.fill(0)
        } finally { rec.release() }
    }

    /** For the engine to mix: all that gave noise. Nothing is left here after. Not on the main thread. */
    fun take(): JSONArray {
        val out = JSONArray()
        val done = java.util.concurrent.CountDownLatch(1)
        handler.post {
            for (s in all() + touch + motion) if (s.off == null && s.noise.fault() == null) out.put(Entropy.source(s.id, s.noise.takeHex())) else s.noise.wipe()
            done.countDown()
        }
        done.await(5, java.util.concurrent.TimeUnit.SECONDS)
        return out
    }

    fun end() {
        if (ended) return
        ended = true
        sm.unregisterListener(listener); sm.unregisterListener(mover)
        handler.post { (all() + touch + motion).forEach { it.noise.wipe() } }
        thread.quitSafely()
    }

    private companion object {
        const val SENSOR_MS = 3000L
        const val RATE_US = 5000   // 200 a second: the most Android gives without another permission

        fun idOf(s: Sensor) = "sensor-" + s.stringType.substringAfterLast("sensor.").replace('_', '-').take(40)
        fun nameOf(s: Sensor) = NAMES[s.type] ?: s.stringType.substringAfterLast("sensor.").replace('_', ' ').replaceFirstChar { it.uppercase() }.take(40)
        val NAMES = mapOf(
            Sensor.TYPE_ACCELEROMETER to "Accelerometer", Sensor.TYPE_ACCELEROMETER_UNCALIBRATED to "Accelerometer, raw", Sensor.TYPE_GYROSCOPE to "Gyroscope",
            Sensor.TYPE_GYROSCOPE_UNCALIBRATED to "Gyroscope, raw", Sensor.TYPE_MAGNETIC_FIELD to "Magnetometer", Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED to "Magnetometer, raw",
            Sensor.TYPE_PRESSURE to "Air pressure", Sensor.TYPE_LIGHT to "Light", Sensor.TYPE_PROXIMITY to "Proximity", Sensor.TYPE_ROTATION_VECTOR to "Rotation",
            Sensor.TYPE_GAME_ROTATION_VECTOR to "Rotation, without compass", Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR to "Rotation, by compass", Sensor.TYPE_AMBIENT_TEMPERATURE to "Air temperature",
            Sensor.TYPE_RELATIVE_HUMIDITY to "Humidity", Sensor.TYPE_HINGE_ANGLE to "Hinge angle",
        )
    }
}
