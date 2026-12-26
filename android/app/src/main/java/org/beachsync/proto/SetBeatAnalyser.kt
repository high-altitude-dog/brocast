package org.beachsync.proto

import android.os.Process
import android.util.Log
import java.io.File

/**
 * Finds the beats and bars of every downloaded set, once, well before it plays (user, 7 Nov), and saves them as `<id>.beats` beside the file.
 * It decodes the file on its own thread at the lowest priority, with its own decoder, so it never touches the audio thread or the stream's ring.
 * Sets already on the phone are done the first time the app opens after this build. The decoded audio stays on the phone.
 */
class SetBeatAnalyser(private val store: LibraryStore) : Thread("set-beats") {
    /** What it's doing now, for the Beat sync view: the set's title and how far through, or null when idle. */
    @Volatile var working: Pair<String, Int>? = null
        private set

    override fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
        while (true) {
            for (item in store.editions.flatMap { it.items }.distinctBy { it.id }) {
                val f = store.file(item.id)
                val out = store.beatsFile(item.id)
                if (!f.exists() || (out.exists() && store.beats(item.id, fresh = true) != null)) continue
                // An older version's file: resolved again from its saved raw results and sound features, in seconds, with no new analysis.
                if (out.exists() && store.featuresFile(item.id).exists() && store.bassFile(item.id).exists()) {
                    val raw = SetBeats.decodeRaw(out.readText())
                    if (raw.isNotEmpty()) {
                        try { save(item.id, out, raw); continue } catch (e: Exception) { Log.w(TAG, "re-resolve ${item.id}", e) }
                    }
                }
                // Sound features missing (from before 32 frames a second, or before the bass note): the beat analysis is kept and only they are worked out again.
                if (out.exists() && !(store.featuresFile(item.id).exists() && store.bassFile(item.id).exists())) {
                    val raw = SetBeats.decodeRaw(out.readText())
                    if (raw.isNotEmpty()) {
                        try { featuresOnly(item, f, out, raw); continue } catch (e: InterruptedException) { return } catch (e: Exception) { Log.w(TAG, "features for ${item.id}", e) }
                        finally { working = null }
                    }
                }
                try { analyse(item, f, out) } catch (e: InterruptedException) { return } catch (e: Exception) { Log.w(TAG, "beats for ${item.id}", e) }
                finally { working = null }
            }
            // Then the bars that aren't 4 beats long, once every set has its beats (BL-018). Only while the features under test are on.
            if (SetBeats.wantBars) for (item in store.editions.flatMap { it.items }.distinctBy { it.id }) {
                val grid = store.beats(item.id, fresh = true) ?: continue
                if (grid.bars != null || grid === barsTried[item.id] || !store.file(item.id).exists()) continue
                barsTried[item.id] = grid
                try { bars(item, grid) } catch (e: InterruptedException) { return } catch (e: Exception) { Log.w(TAG, "bars for ${item.id}", e) }
            }
            try { sleep(RESCAN_MS) } catch (_: InterruptedException) { return }
        }
    }

    private val barsTried = HashMap<String, SetBeats>()

    /** Finds the bars of other lengths and saves them. A set whose grid came from the station has no sound features here: they're worked out and not kept. */
    private fun bars(item: LibraryItem, grid: SetBeats) {
        val started = System.nanoTime()
        val saved = store.featuresFile(item.id).exists() && store.bassFile(item.id).exists()
        val (feat, bass) = if (saved) readFloats(store.featuresFile(item.id)) to readFloats(store.bassFile(item.id)) else soundOf(item)
        val found = SetBars.find(grid, feat, bass)
        val tmp = File(store.barsFile(item.id).path + ".tmp")
        tmp.writeText(found.encode(grid))
        if (!tmp.renameTo(store.barsFile(item.id))) throw IllegalStateException("couldn't save ${item.id}.bars")
        grid.bars = found
        Log.i(TAG, "${item.id}: bars not in 4: ${found.spans.joinToString { s -> (if (s.odd >= 0) "one of ${s.beats[s.odd]}" else "${s.starts.size} of ${s.metre}") + " at ${s.from / 48000} s (${s.confidence})" }.ifEmpty { "none" }}; " +
            "unsure ${found.unsure}; ${(System.nanoTime() - started) / 1_000_000L} ms, features ${if (saved) "saved" else "worked out"}")
    }

    private fun soundOf(item: LibraryItem): Pair<FloatArray, FloatArray> {
        val n = item.seconds.toInt()
        val feat = FloatArray(n * BeatFeatures.PER_S * BeatFeatures.BANDS); val bass = FloatArray(n * BassChroma.PER_S * BassChroma.PCS)
        val decoder = OpusDecoder(); val features = BeatFeatures(); val chroma = BassChroma()
        try {
            OpusFile(store.file(item.id)).use { file ->
                for (b in 0 until n) {
                    val pcm = decoder.decode(file.block(b.toLong()))
                    features.block(pcm).let { it.copyInto(feat, b * it.size) }
                    chroma.block(pcm).let { it.copyInto(bass, b * it.size) }
                }
            }
        } finally { decoder.close() }
        return feat to bass
    }

    private fun analyse(item: LibraryItem, f: File, out: File) {
        val grid = BeatGrid()
        val decoder = OpusDecoder()
        val blocks = ArrayDeque<ShortArray>()
        // Progress is saved every 10 windows, so a restart or an app update carries on where it stopped instead of starting the set again.
        val part = File(out.path + ".part")
        val raw = ArrayList<BeatGrid.Result?>(SetBeats.decodeRaw(if (part.exists()) part.readText() else ""))
        val resumedAt = raw.size
        // The sound's band energies, for the bar starts: kept beside the set (about 1.3 MB an hour) so a better resolve later needs no new analysis.
        val featFile = store.featuresFile(item.id)
        val perBlock = BeatFeatures.PER_S * BeatFeatures.BANDS
        val firstBlock = SetBeats.WINDOW_S * raw.size
        java.io.RandomAccessFile(featFile, "rw").use { it.setLength(minOf(it.length(), firstBlock * perBlock * 4L)) }
        val features = BeatFeatures()
        val featOut = java.io.DataOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(featFile, true)))
        val bassFile = store.bassFile(item.id)
        java.io.RandomAccessFile(bassFile, "rw").use { it.setLength(minOf(it.length(), firstBlock * BassChroma.PER_S * BassChroma.PCS * 4L)) }
        val bass = BassChroma()
        val bassOut = java.io.DataOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(bassFile, true)))
        val started = System.nanoTime()
        var decodeNs = 0L; var analyseNs = 0L
        try {
            OpusFile(f).use { file ->
                for (b in firstBlock until item.seconds) {
                    val t0 = System.nanoTime()
                    val pcm = decoder.decode(file.block(b))
                    val t1 = System.nanoTime(); decodeNs += t1 - t0
                    blocks.addLast(pcm)
                    for (v in features.block(pcm)) featOut.writeFloat(v)
                    for (v in bass.block(pcm)) bassOut.writeFloat(v)
                    if (blocks.size > SetBeats.LENGTH_S) blocks.removeFirst()
                    // Window w is the 16 s from block 8w: the same windows the live tracker uses.
                    val first = b - SetBeats.LENGTH_S + 1
                    if (first >= 0 && first % SetBeats.WINDOW_S == 0L && blocks.size == SetBeats.LENGTH_S) {
                        raw.add(grid.analyse(first, blocks.toList()))
                        if (raw.size % 10 == 0) { featOut.flush(); bassOut.flush(); part.writeText(SetBeats(emptyList()).encode(raw)) }
                    }
                    if (b % 10 == 0L) working = item.title to (100 * b / item.seconds.coerceAtLeast(1)).toInt()
                    analyseNs += System.nanoTime() - t1
                }
            }
        } finally { decoder.close(); featOut.close(); bassOut.close() }
        save(item.id, out, raw)
        part.delete()
        Log.i(TAG, "${item.id}: ${raw.size} windows (from $resumedAt), ${raw.count { it != null }} with a beat, in ${(System.nanoTime() - started) / 1_000_000_000L} s: " +
            "decode ${decodeNs / 1_000_000_000L} s, analysis ${analyseNs / 1_000_000_000L} s")
    }

    /** Resolves the grid from [raw] and the saved features, saves it, and carries this phone's corrections over from the grid it replaces. */
    private fun save(id: String, out: File, raw: List<BeatGrid.Result?>) {
        val old = if (out.exists()) SetBeats.decode(out.readText(), anyVersion = true) else null
        val grid = SetBeats.resolve(raw, readFloats(store.featuresFile(id)), readFloats(store.bassFile(id)))
        val tmp = File(out.path + ".tmp")
        tmp.writeText(grid.encode(raw))
        if (!tmp.renameTo(out)) throw IllegalStateException("couldn't save ${out.name}")
        if (old != null && old.windows.size == grid.windows.size) store.carryBarFixes(id, old, grid)
    }

    /** Works out only the missing sound features (band energies and/or bass note; decode, no beat analysis), then resolves the grid from the saved raw results. */
    private fun featuresOnly(item: LibraryItem, f: File, out: File, raw: List<BeatGrid.Result?>) {
        val featFile = store.featuresFile(item.id); val bassFile = store.bassFile(item.id)
        val needFeat = !featFile.exists(); val needBass = !bassFile.exists()
        val featPart = File(featFile.path + ".part"); val bassPart = File(bassFile.path + ".part")
        val decoder = OpusDecoder()
        val features = BeatFeatures(); val bass = BassChroma()
        val started = System.nanoTime()
        try {
            java.io.DataOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(featPart))).use { featOut ->
                java.io.DataOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(bassPart))).use { bassOut ->
                    OpusFile(f).use { file ->
                        for (b in 0 until item.seconds) {
                            val pcm = decoder.decode(file.block(b))
                            if (needFeat) for (v in features.block(pcm)) featOut.writeFloat(v)
                            if (needBass) for (v in bass.block(pcm)) bassOut.writeFloat(v)
                            if (b % 10 == 0L) working = item.title to (100 * b / item.seconds.coerceAtLeast(1)).toInt()
                        }
                    }
                }
            }
        } finally { decoder.close() }
        if (needFeat && !featPart.renameTo(featFile)) throw IllegalStateException("couldn't save ${featFile.name}")
        if (needBass && !bassPart.renameTo(bassFile)) throw IllegalStateException("couldn't save ${bassFile.name}")
        featPart.delete(); bassPart.delete()
        save(item.id, out, raw)
        store.oldFeaturesFile(item.id).delete()
        Log.i(TAG, "${item.id}: features again (bands $needFeat, bass $needBass) in ${(System.nanoTime() - started) / 1_000_000_000L} s")
    }

    private fun readFloats(f: File): FloatArray {
        val n = (f.length() / 4).toInt()
        val out = FloatArray(n)
        java.io.DataInputStream(java.io.BufferedInputStream(java.io.FileInputStream(f))).use { for (i in 0 until n) out[i] = it.readFloat() }
        return out
    }

    companion object {
        private const val TAG = "SetBeats"
        private const val RESCAN_MS = 30_000L

        @Volatile private var only: SetBeatAnalyser? = null

        /** Starts the one analyser, if it isn't running. Safe to call more than once. */
        @Synchronized
        fun begin(store: LibraryStore): SetBeatAnalyser = only?.takeIf { it.isAlive } ?: SetBeatAnalyser(store).also { only = it; it.isDaemon = true; it.start() }

        fun current(): SetBeatAnalyser? = only
    }
}
