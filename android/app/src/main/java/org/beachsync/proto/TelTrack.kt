package org.beachsync.proto

import kotlin.math.abs

/**
 * Logging only (user, 7 Dec): the phone's wall clock (TEL, [TelecomTime]) against NTP and GPS, to learn whether TEL plus a measured offset
 * could later serve as a time source. Never a time source here, never the audio thread. On each NTP round and each accepted GPS fit,
 * a row in the run's tel.csv: TEL minus the source (ms) and wall minus boot (ns). A wall-minus-boot change of more than [STEP_NS] between
 * samples means Android re-set the clock: logged as an event through [onStep]. Session sets [log] and [onStep] for a run.
 */
object TelTrack {
    @Volatile var log: CsvLog? = null
    @Volatile var onStep: ((String, String) -> Unit)? = null
    private var lastWallMinusBoot = Long.MIN_VALUE
    const val STEP_NS = 50_000_000L
    const val HEADER = "boot_ns,source,tel_minus_src_ms,wall_minus_boot_ns,step_ms"

    /** [srcUtc]: the source's UTC at boot-clock instant [boot] (ns). [src]: "NTP" or "GPS". */
    @Synchronized
    fun sample(src: String, boot: Long, srcUtc: Long) {
        val tel = TelecomTime.utcAt(boot)
        val wmb = tel - boot
        val step = if (lastWallMinusBoot == Long.MIN_VALUE) 0L else wmb - lastWallMinusBoot
        lastWallMinusBoot = wmb
        log?.row(boot, src, (tel - srcUtc) / 1e6, wmb, if (step != 0L) step / 1e6 else null)
        if (abs(step) > STEP_NS) {
            val detail = "wall minus boot moved ${String.format(java.util.Locale.US, "%.1f", step / 1e6)} ms; TEL minus $src now " +
                String.format(java.util.Locale.US, "%.1f", (tel - srcUtc) / 1e6) + " ms"
            android.util.Log.i("BrocastTEL", "phone clock stepped: $detail")
            onStep?.invoke("Phone clock stepped (Android re-set it)", detail)
        }
    }
}
