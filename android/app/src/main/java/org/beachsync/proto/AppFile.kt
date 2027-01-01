package org.beachsync.proto

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Send the app itself (hand-off 91 §5, BL-192): this phone's own copy of Brocast's installer, for Android's share sheet, so it goes phone to phone with no
 * internet. Read from where Android keeps it, never copied. The other files are the copy of Your moments (hand-off 94 §5) and the saved tests (hand-off 79 §6),
 * made when they're asked for.
 * An event's picture has a file for each shape, and others for the sharing tile's own picture, so that making one never spoils the other while an app still reads it.
 * Only the app that was picked in the share sheet may read either.
 */
class AppFile : ContentProvider() {
    private fun apk(): File? = context?.applicationInfo?.takeIf { it.splitSourceDirs.isNullOrEmpty() }?.let { File(it.sourceDir) }?.takeIf { it.isFile }
    private fun file(uri: Uri): File? = when (uri.path) { "/$NAME" -> apk(); "/$MOMENTS" -> context?.let { File(org.beachsync.proto.ui.Goosebumps.pictures(it), MOMENTS) }?.takeIf { it.isFile }
        "/$TESTS" -> context?.let { SavedTests.zipFile(it) }?.takeIf { it.isFile }; "/$PRINT" -> context?.let { print(it) }?.takeIf { it.isFile }; else -> shapeOf(uri)?.let { (s, tile) -> context?.let { poster(it, s, tile) } }?.takeIf { it.isFile } }

    override fun onCreate() = true
    override fun getType(uri: Uri) = when (uri.path) { "/$NAME" -> TYPE; "/$MOMENTS", "/$TESTS" -> "application/zip"; "/$PRINT" -> PDF; else -> if (shapeOf(uri) != null) PICTURE else null }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("$uri")
        return ParcelFileDescriptor.open(file(uri) ?: throw FileNotFoundException("$uri"), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? {
        val f = file(uri) ?: return null
        val columns = (projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
        return MatrixCursor(columns.toTypedArray()).apply { addRow(columns.map { if (it == OpenableColumns.SIZE) f.length() else uri.lastPathSegment }) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

    companion object {
        private const val NAME = "Brocast.apk"
        private const val TYPE = "application/vnd.android.package-archive"
        private const val MOMENTS = "goosebumps.zip"
        private const val TESTS = "brocast-tests.zip"
        private const val PICTURE = "image/jpeg"
        private const val PRINT = "brocast-print.pdf"
        private const val PDF = "application/pdf"
        private fun name(s: PosterShape, tile: Boolean) = "brocast-${if (tile) "share-" else ""}${s.name.lowercase(java.util.Locale.ROOT)}.jpg"
        private fun shapeOf(uri: Uri) = PosterShape.entries.flatMap { listOf(it to false, it to true) }.firstOrNull { (s, tile) -> uri.path == "/" + name(s, tile) }

        /** The last picture that was made in this shape (ui/Poster.kt), in the cache: Android clears it when it needs the room. [tile]: the sharing tile's (ui/SharePicture.kt). */
        fun poster(ctx: Context, s: PosterShape, tile: Boolean = false) = File(ctx.cacheDir, name(s, tile))

        /** The last sheet of posters or stickers that was made (ui/DesignDraw.kt), in the cache too. */
        fun print(ctx: Context) = File(ctx.cacheDir, PRINT)
        fun sendPrint(ctx: Context) = share(ctx, PRINT, PDF, "Share the PDF")

        /** Android's share sheet with the app in it. False if this install can't be sent whole. */
        fun send(ctx: Context): Boolean {
            if (!ctx.applicationInfo.splitSourceDirs.isNullOrEmpty()) return false
            return share(ctx, NAME, TYPE, "Send Brocast")
        }

        /** Android's share sheet with the copy that [org.beachsync.proto.ui.Goosebumps.copy] made. */
        fun sendMoments(ctx: Context) = share(ctx, MOMENTS, "application/zip", "Save a copy")

        /** Android's share sheet with the zip that [SavedTests.zip] made. */
        fun sendTests(ctx: Context) = share(ctx, TESTS, "application/zip", "Share")

        /** Android's share sheet with the poster, and the words to post with it for the apps that take both. */
        fun sendPoster(ctx: Context, s: PosterShape, words: String, tile: Boolean = false) = share(ctx, name(s, tile), PICTURE, "Share the picture", words)

        /** The picture straight to one app, and to its [screen] if that's known. Only the picture: no words, no app id. */
        fun post(ctx: Context, s: PosterShape, app: String, screen: String?, tile: Boolean = false): Boolean {
            val to = sending(ctx, name(s, tile), PICTURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (screen != null) to.setClassName(app, screen) else to.setPackage(app)
            return runCatching { ctx.startActivity(to) }.isSuccess
        }

        private fun sending(ctx: Context, name: String, type: String): Intent {
            val uri = Uri.Builder().scheme("content").authority(ctx.packageName + ".app").path(name).build()
            val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri(name, uri)
            return send
        }

        private fun share(ctx: Context, name: String, type: String, title: String, words: String? = null): Boolean {
            val send = sending(ctx, name, type)
            if (words != null) send.putExtra(Intent.EXTRA_TEXT, words)
            return runCatching { ctx.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
    }
}
