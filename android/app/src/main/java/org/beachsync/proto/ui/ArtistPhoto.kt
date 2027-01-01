package org.beachsync.proto.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.beachsync.proto.NameTag
import org.beachsync.proto.FlowTime
import org.beachsync.proto.LibraryItem
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.shownAt
import java.io.File

/** The library item the shared timeline has at the ear, from flowtime (or the wall clock before there is a fit). */
internal fun nowPlayingItem(lib: LibraryStore?, boot: Long): LibraryItem? {
    lib ?: return null
    val utc = FlowTime.fit()?.utcAt(boot) ?: (System.currentTimeMillis() * 1_000_000L)
    return shownAt(lib.editions, lib.dMs, utc)?.first
}

/** Decodes a photo off the main thread, scaled down so no more than about [maxPx] pixels wide are held in memory. Null when there is none. */
@Composable
internal fun rememberPhoto(file: File?, maxPx: Int): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(null, file?.path, file?.lastModified()) {
        value = if (file == null || !file.exists()) null else withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxPx) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }
    }
    return bitmap
}

internal fun initialsOf(text: String): String =
    text.split(' ', '&', '-').filter { it.isNotBlank() && it[0].isLetterOrDigit() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }

/** A 52 px artist photo beside the title; with no photo yet, the artist's initials. Opens the full-screen viewer. */
@Composable
internal fun ArtistThumb(lib: LibraryStore?, item: LibraryItem?, size: androidx.compose.ui.unit.Dp = 52.dp, flags: List<String> = emptyList(), open: () -> Unit) {
    val pf = item?.let { lib?.photo(it.id) }
    val photo = rememberPhoto(pf, 320)
    val shape = RoundedCornerShape(if (size > 60.dp) 12.dp else 10.dp)
    val label = item?.artist?.ifEmpty { null } ?: item?.title ?: "Artist"
    Box(Modifier.size(size)) {
    Box(
        Modifier.size(size).clip(shape).background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape)
            .clickable(enabled = item != null, role = Role.Button, onClick = open).semantics { contentDescription = "Photo of $label. Opens full screen." },
        Alignment.Center,
    ) {
        if (photo != null) Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else BasicText(initialsOf(label), style = Tokens.Text.bodyStrong.style(Ink.textSecondary))
    }
    // The artist's flag (hand-off 71): 35x27 on the photo's bottom-right corner, a 3 dp card-colour ring, 8 dp overhang; two artists side by side.
    if (flags.isNotEmpty()) Row(Modifier.align(Alignment.BottomEnd).offset(8.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        flags.take(2).forEach { c -> Box(Modifier.background(Ink.surface, RoundedCornerShape(5.dp)).padding(3.dp)) { FlagRect(c, 35.dp, 27.dp) } }
    }
    }
}

/**
 * Full-screen artist photo (hand-off 16): the photo on black, a close button, and a caption over a dark gradient. Tap anywhere to close.
 * Shows the set tapped on Kept ([itemId]), else the one playing now.
 */
@Composable
fun ArtistPhotoScreen(state: BenchState, itemId: String? = null, back: () -> Unit) {
    Named(NameTag.ARTIST)
    val boot = org.beachsync.proto.Session.nowBoot()
    val lib = state.library
    val playing = nowPlayingItem(lib, boot)
    val item = itemId?.let { id -> lib?.editions?.asSequence()?.flatMap { it.items.asSequence() }?.firstOrNull { it.id == id } } ?: playing
    val photo = rememberPhoto(item?.let { lib?.photo(it.id, "9x16") }, 1440)
    Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClick = back)) {
        if (photo != null) Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else BasicText(initialsOf(item?.artist?.ifEmpty { null } ?: item?.title ?: "?"), Modifier.align(Alignment.Center), Tokens.Text.screenTitle.style(Ink.textSecondary).copy(fontSize = 72.sp))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f))))
        Box(
            Modifier.safeDrawingPadding().padding(12.dp).size(Tokens.Space.touchTarget.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape).align(Alignment.TopEnd)
                .clickable(role = Role.Button, onClick = back).semantics { contentDescription = "Close" },
            Alignment.Center,
        ) { BasicText("×", style = Tokens.Text.screenTitle.style(Color.White)) }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (item?.id == playing?.id) BasicText("NOW PLAYING", style = Tokens.Text.eyebrow.style(Color.White.copy(alpha = 0.7f)))
            // Hand-off 71: the artist's flag and country in .2em caps above a 26 sp name; nothing when unknown. Read once as "from <country>".
            val cs = item?.let { lib?.artistOf(it.id) }?.second.orEmpty()
            val from = cs.take(2).joinToString(" and ") { countryName(it) }
            if (cs.isNotEmpty()) Row(Modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                cs.take(2).forEach { FlagRect(it, 45.dp, 34.dp) }
                BasicText(cs.take(2).joinToString(" · ") { countryName(it).uppercase() }, style = Tokens.Text.eyebrow.style(Color.White.copy(alpha = 0.85f)).copy(letterSpacing = 0.2.em))
            }
            val name = item?.artist?.ifEmpty { null } ?: item?.title ?: ""
            BasicText(name, Modifier.semantics { contentDescription = name + if (from.isNotEmpty()) ", from $from" else "" }, Tokens.Text.screenTitle.style(Color.White).copy(fontSize = 26.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            // "heard with listeners in N countries": connected listeners who share their country, up to 5 flags; hidden when none.
            val heard = org.beachsync.proto.PearsEngine.view?.listenerPeers?.let { topCountries(it) }.orEmpty()
            if (heard.isNotEmpty()) Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText("heard with listeners in ${heard.size} countr${if (heard.size == 1) "y" else "ies"}", style = Tokens.Text.small.style(Color.White.copy(alpha = 0.75f)))
                Spacer(Modifier.width(2.dp))
                heard.take(5).forEach { (c, _) -> FlagRect(c, 16.dp, 12.dp) }
            }
            if (item?.artist?.isNotEmpty() == true) BasicText(item.title, style = Tokens.Text.body.style(Color.White.copy(alpha = 0.8f)), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
