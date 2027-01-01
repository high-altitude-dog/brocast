package org.beachsync.proto.ui

import android.app.Activity
import android.content.Context
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.beachsync.proto.*

/*
 * One thing at a time (hand-off 97, BL-215): the two shapes for every message. A card is something to know while the music plays; a page, something to
 * settle before going on. Both say what it's about (small), what happened (large, six words at most) and what it means (first what still works), then one
 * thing to do and at most one way out. Use these for any new message. Never a sheet over the music, two filled buttons, red, or the word "error".
 */

/** The card's border: nothing has stopped; good news; something isn't working and the listener can fix it. */
enum class Tone { QUIET, GOOD, FIX }
enum class Look { FILLED, OUTLINE, WORD }
class Act(val text: String, val look: Look = Look.FILLED, val on: Boolean = true, val go: () -> Unit)

private fun about(size: Float) = Tokens.Text.body.style(Ink.textSecondary).copy(fontSize = size.sp)
private fun happened(size: Float, tight: Float) = Tokens.Text.screenTitle.style().copy(fontSize = size.sp, lineHeight = (size * 1.08f).sp, letterSpacing = tight.em)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MessageCard(about: String, happened: String, means: String, tone: Tone = Tone.QUIET, first: Act? = null, second: Act? = null, middle: (@Composable () -> Unit)? = null) {
    val shape = RoundedCornerShape(18.dp)
    val c = when (tone) { Tone.QUIET -> null; Tone.GOOD -> Ink.accent; Tone.FIX -> Ink.warn }
    Column(
        Modifier.fillMaxWidth().nameTag(NameTag.MESSAGE_CARD).background(Ink.surface, shape).background(c?.copy(alpha = 0.07f) ?: Color.Transparent, shape)
            .border(if (c != null) Tokens.Stroke.emphasis.dp else Tokens.Stroke.card.dp, c ?: Ink.border, shape).padding(16.dp),
        Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp)) {
            BasicText(about, style = about(14f))
            BasicText(happened, Modifier.semantics { heading() }, happened(27f, -0.03f))
            middle?.invoke()
            BasicText(means, style = about(14f).copy(lineHeight = 20.sp))
        }
        if (first != null || second != null) FlowRow(Modifier.padding(top = 2.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { first?.let { CardButton(it) }; second?.let { CardButton(it) } }
    }
}

@Composable
private fun CardButton(a: Act) {
    val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
    val shape = when (a.look) { Look.FILLED -> Modifier.background(Ink.accent, pill); Look.OUTLINE -> Modifier.border(1.dp, Ink.muted, pill); Look.WORD -> Modifier }
    Box(Modifier.heightIn(min = 44.dp).then(shape).clickable(role = Role.Button, onClick = a.go).padding(horizontal = 18.dp, vertical = 11.dp), Alignment.Center) {
        BasicText(a.text, style = Tokens.Text.bodyStrong.style(when (a.look) { Look.FILLED -> Ink.onAccent; Look.OUTLINE -> Ink.text; Look.WORD -> Ink.accent }))
    }
}

/** The page's one filled button, or the way out under it. Full width, 54 dp. */
@Composable
internal fun PageButton(a: Act) {
    val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).then(if (a.look == Look.FILLED) Modifier.background(if (a.on) Ink.accent else Ink.track, pill) else if (a.look == Look.OUTLINE) Modifier.border(1.dp, Ink.muted, pill) else Modifier)
            .clickable(a.on, role = Role.Button, onClick = a.go).padding(horizontal = 16.dp, vertical = 12.dp), Alignment.Center,
    ) { BasicText(a.text, style = Tokens.Text.bodyStrong.style(if (!a.on) Ink.muted else when (a.look) { Look.FILLED -> Ink.onAccent; Look.OUTLINE -> Ink.text; Look.WORD -> Ink.accent }).copy(fontSize = 17.sp, textAlign = TextAlign.Center)) }
}

@Composable
internal fun BackArrow(back: () -> Unit) = Canvas(Modifier.size(Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = back).padding(14.dp).semantics { contentDescription = "Back" }) {
    val w = size.width; val line = 2.dp.toPx()
    drawLine(Ink.text, Offset(w * 0.65f, w * 0.1f), Offset(w * 0.25f, w * 0.5f), line, StrokeCap.Round)
    drawLine(Ink.text, Offset(w * 0.25f, w * 0.5f), Offset(w * 0.65f, w * 0.9f), line, StrokeCap.Round)
}

/** [size] in sp, or less where the longest word wouldn't fit across [wide], or the whole would take more than [lines]. */
private fun fitted(text: String, size: Float, wide: Dp, scale: Float, lines: Int): Float {
    val longest = text.split(' ', '\n').maxOf { it.length }.coerceAtLeast(1)
    val s = minOf(size, wide.value / (longest * 0.58f * scale))
    val perLine = (wide.value / (s * 0.5f * scale)).toInt().coerceAtLeast(1)
    return if ('\n' !in text && text.length > perLine * lines) minOf(s, 44f) else s
}

/**
 * The page: the words in the middle of the space above the buttons. [title]: small, beside the arrow. [note]: a quiet line above the buttons, where there's
 * nothing to press for the thing itself. [middle]: between what happened and what it means. [rows]: instead of buttons.
 */
@Composable
internal fun MessagePage(
    about: String?, happened: String, means: String, back: (() -> Unit)?, size: Float = 48f, title: String? = null, note: String? = null, first: Act? = null, second: Act? = null,
    middle: (@Composable () -> Unit)? = null, rows: (@Composable ColumnScope.() -> Unit)? = null,
) {
    if (back != null) BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().padding(horizontal = Tokens.Space.screenPaddingSide.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back != null) BackArrow(back)
            if (title != null) BasicText(title, style = Tokens.Text.body.style())
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 4.dp), Alignment.CenterStart) {
            val sp = fitted(happened, size, maxWidth, LocalDensity.current.fontScale, 2)
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp), Arrangement.spacedBy(14.dp)) {
                if (about != null) BasicText(about, style = about(15f))
                BasicText(happened, Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, happened(sp, -0.045f))
                middle?.invoke()
                BasicText(means, Modifier.widthIn(max = 300.dp), about(15f).copy(lineHeight = 22.sp))
            }
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(6.dp)) {
            if (note != null) BasicText(note, Modifier.fillMaxWidth().padding(bottom = 6.dp), Tokens.Text.small.style(Ink.muted).copy(textAlign = TextAlign.Center))
            rows?.invoke(this)
            first?.let { PageButton(it) }; second?.let { PageButton(it) }
        }
    }
}

/** One thing that can be opened, with a word on its state at the right. A thin line above it. */
@Composable
internal fun PlainRow(text: String, right: String = "", tint: Color = Ink.muted, go: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = go)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.border))
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BasicText(text, Modifier.weight(1f), Tokens.Text.body.style().copy(fontSize = 17.sp))
            if (right.isNotEmpty()) BasicText(right, style = Tokens.Text.small.style(tint).copy(fontSize = 13.sp))
        }
    }
}

// ---- Home's one slot: a fault, a full phone, a station that needs more room ----

/** Which of the three is due, once a second, and what the listener has answered. UI thread. */
object Notices {
    var card by mutableStateOf<Notice?>(null)
        private set
    private var fullNo = false
    private var roomyS = 0
    private var loaded = false
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cards", Context.MODE_PRIVATE)
    private fun room(station: String) = "roomNo:" + station.take(16)

    fun tick(ctx: Context, station: String) {
        if (!loaded) { loaded = true; fullNo = prefs(ctx).getBoolean("fullNo", false); ReleaseNews.load(ctx) }
        val sp = PearsEngine.view?.space
        // Asked again only once there has been room for a minute: the engine's first word after a start may not know yet.
        roomyS = if (sp != null && sp.state != "full") roomyS + 1 else 0
        if (fullNo && roomyS >= 60) { fullNo = false; prefs(ctx).edit().remove("fullNo").apply() }
        card = pickNotice(NoticeFacts(System.currentTimeMillis(), ReleaseNews.news?.withdrawn != null, ReleaseNews.putAwayMs, sp?.state, sp?.needBytes ?: 0L, fullNo, prefs(ctx).getLong(room(station), 0L), StopNews.news != null))
    }
    fun notNow(ctx: Context) { when (card) { Notice.FAULT -> ReleaseNews.notNow(ctx); Notice.STOPPED -> StopNews.answered(ctx); Notice.FULL -> { fullNo = true; roomyS = 0; prefs(ctx).edit().putBoolean("fullNo", true).apply() }; else -> {} }; card = null }
    fun keepRoom(ctx: Context, station: String, needBytes: Long) { prefs(ctx).edit().putLong(room(station), needBytes).apply(); card = null }
}

@Composable
internal fun NoticeCard(n: Notice, station: String, openKept: () -> Unit) {
    val ctx = LocalContext.current
    val no = Act("Not now", Look.WORD) { Notices.notNow(ctx) }
    when (n) {
        Notice.FAULT -> {
            val news = ReleaseNews.news ?: return
            val why = news.withdrawn?.trim()?.trimEnd('.')?.replaceFirstChar { it.uppercase() } ?: return
            val off = news.off.mapNotNull(::offName)
            val names = if (off.size > 1) off.dropLast(1).joinToString(", ") + " and " + off.last() else off.firstOrNull()
            MessageCard(
                "Version ${BuildConfig.VERSION_NAME} has a fault", if (news.newest != null) "Get version ${news.newest}" else "A new version is on its way",
                "$why. " + (if (names != null) "Until you update, $names ${if (off.size > 1 || off[0].endsWith("s")) "are" else "is"} off. " else "") + "The music plays on.",
                Tone.FIX, if (news.newest != null) Act("Get version ${news.newest}") { ReleaseNews.openPage(ctx) } else null, no,
            )
        }
        Notice.STOPPED -> StopCard(StopNews.news ?: return, no)
        Notice.FULL -> MessageCard("This phone is nearly full", "No room for more music", "What’s here plays on. The rest plays from the network and isn’t kept. When there’s space again, it carries on by itself.",
            Tone.QUIET, Act("See what’s kept", Look.OUTLINE, go = openKept), no)
        Notice.ROOM -> {
            val sp = PearsEngine.view?.space ?: return
            val ask = roomToAsk(sp.needBytes)
            MessageCard("This station needs more room", "${wholeGb(sp.needBytes)} of music",
                if (sp.heldBack == 1) "One set doesn’t fit in what you’ve allowed, so it plays from the network." else "${sp.heldBack} sets don’t fit in what you’ve allowed, so they play from the network.",
                Tone.QUIET, Act("Allow ${wholeGb(ask)}") { PearsEngine.allowSpace(ctx, ask) }, Act("Keep ${wholeGb(sp.limitBytes)}", Look.OUTLINE) { Notices.keepRoom(ctx, station, sp.needBytes) }) {
                Column(Modifier.padding(vertical = 2.dp), Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth().height(4.dp).background(Ink.faint, RoundedCornerShape(2.dp))) {
                        Box(Modifier.fillMaxWidth((sp.limitBytes.toFloat() / sp.needBytes.coerceAtLeast(1)).coerceIn(0.02f, 1f)).fillMaxHeight().background(Ink.text, RoundedCornerShape(2.dp)))
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        BasicText("${wholeGb(sp.limitBytes)} allowed", style = Tokens.Text.small.style(Ink.muted))
                        BasicText("${wholeGb(sp.needBytes)} in all", style = Tokens.Text.small.style(Ink.muted))
                    }
                }
            }
        }
    }
}

/** Made quiet on the page over the lock screen. Without this, Home would look as if it played. */
@Composable
internal fun QuietCard(s: Session) = MessageCard("You made it quiet", "No sound from this phone", "It’s still in step with the others, so the music comes straight back.", first = Act("Hear it") { s.makeQuiet(false) })

private fun offName(f: String) = when (f) {
    ReleaseNews.BLOSSOM -> "Blossom servers"
    ReleaseNews.TIME -> "time from nearby phones"
    ReleaseNews.REACTIONS -> "reactions"
    ReleaseNews.FIND -> "the list of stations"
    ReleaseNews.OWN_STATION -> "your own station"
    else -> null
}

/** What this phone has heard of other versions. */
internal fun versionWords(): String { val news = ReleaseNews.news; return when {
        news == null -> "Nothing heard about other versions yet"
        news.newest != null -> "Version ${news.newest} is out"
        news.withdrawn != null -> "This version has a fault. A new one is on its way"
        news.expired -> "No news of versions for a while"
        else -> "The newest version"
} }

/** Last on the Settings page, for everyone: this version, and what's known of newer ones. */
@Composable
internal fun VersionRow() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { ReleaseNews.load(ctx) }
    NavRow("Brocast ${BuildConfig.VERSION_NAME}", versionWords()) { ReleaseNews.openPage(ctx) }
}

// ---- The 24 words, typed ----

/** Why the words weren't taken, and what can be done about it instead. */
class WordsNo(val text: String, val act: String? = null, val go: (suspend (String) -> WordsNo?)? = null)

/** Runs [f], and says what was wrong with the words if it throws. [other]: they're whole, but for something else. */
internal suspend fun tryWords(f: suspend () -> Unit, other: () -> WordsNo): WordsNo? =
    try { f(); null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Rpc.RpcException) {
        when (e.code) {
            "WORDS" -> WordsNo("One of them is wrong, or two have changed places. Compare them with your paper.")
            "WORDS_OTHER" -> other()
            "HAVE_ONE" -> WordsNo("This phone has another station already. One phone runs one station for now.")
            else -> WordsNo("It didn’t work. Try again.")
        }
    } catch (e: Exception) { WordsNo("It didn’t work. Try again.") }

/** Not in a screenshot, a recording or the list of recent apps while this is on screen. */
@Composable
internal fun NoScreenshots() {
    val activity = LocalContext.current as? Activity
    DisposableEffect(Unit) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/** Each word is checked when the space after it is typed. [use] takes the words, and answers with why not; null when they were right. */
@Composable
internal fun TypeWordsPage(title: String, warn: String?, note: String?, button: String, back: () -> Unit, use: suspend (String) -> WordsNo?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val book = remember { WordBook.parse(ctx.assets.open("recovery-words.json").bufferedReader().use { it.readText() }) }
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var no by remember { mutableStateOf<WordsNo?>(null) }
    var busy by remember { mutableStateOf(false) }
    var drawn by remember { mutableStateOf<TextLayoutResult?>(null) }
    NoScreenshots()
    BackHandler(onBack = back)
    val look = remember(field.text) { book.look(field.text) }
    val n = look.typed.size
    fun send(f: suspend (String) -> WordsNo?) { if (busy) return; busy = true; val text = field.text; scope.launch { no = f(text); if (no == null) field = TextFieldValue(""); busy = false } }
    Column(Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().padding(horizontal = Tokens.Space.screenPaddingSide.dp)) {
        BackArrow(back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp), Arrangement.spacedBy(12.dp)) {
            BasicText(title, Modifier.semantics { heading() }, happened(44f, -0.045f))
            BasicText("In order, with spaces. The first four letters of each are enough.", Modifier.widthIn(max = 300.dp), about(15f).copy(lineHeight = 22.sp))
            BasicTextField(
                field, { if (it.text.length <= 600) { if (it.text != field.text) no = null; field = it } },
                Modifier.fillMaxWidth().padding(top = 12.dp).drawBehind {
                    // An amber line under each word that isn't on the list. The layout can be a frame behind the text.
                    val d = drawn ?: return@drawBehind
                    if (d.layoutInput.text.text != field.text) return@drawBehind
                    for (w in look.typed) if (w.word == null && w.ended) {
                        val a = d.getBoundingBox(w.start); val b = d.getBoundingBox(w.end - 1)
                        drawLine(Ink.warn, Offset(a.left, b.bottom), Offset(if (b.top == a.top) b.right else size.width, b.bottom), 2.dp.toPx())
                    }
                }.semantics { contentDescription = "The 24 words" },
                minLines = 3, textStyle = Tokens.Text.body.style().copy(fontSize = 23.sp, lineHeight = 33.sp), cursorBrush = SolidColor(Ink.accent), onTextLayout = { drawn = it },
                // A keyboard that learns words must not learn these.
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.muted))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                    if (look.bad >= 0) {
                        val at = "Word ${look.bad + 1}"
                        if (look.offers.isEmpty()) BasicText("$at isn’t one of the words. Look at it again.", style = Tokens.Text.body.style(Ink.warn))
                        else {
                            BasicText("$at: did you mean", style = Tokens.Text.body.style(Ink.warn))
                            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp)) {
                                for (o in look.offers) Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClickLabel = "Use $o") {
                                    val w = look.typed[look.bad]; val t = field.text.replaceRange(w.start, w.end, o)
                                    field = TextFieldValue(t, TextRange(t.length)); no = null
                                }, Alignment.CenterStart) { BasicText("$o?", style = Tokens.Text.bodyStrong.style().copy(textDecoration = TextDecoration.Underline)) }
                            }
                        }
                    } else if (n > WordBook.COUNT) BasicText("That’s $n words. There are 24.", style = Tokens.Text.body.style(Ink.warn))
                    no?.let { BasicText(it.text, style = Tokens.Text.body.style(Ink.warn)) }
                }
                BasicText("${look.good} of 24", style = Tokens.Text.body.style(Ink.muted))
            }
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
            if (warn != null) BasicText(warn, style = Tokens.Text.body.style(Ink.warn))
            if (note != null) BasicText(note, style = Tokens.Text.small.style(Ink.muted))
            val other = no?.go
            if (other != null) PageButton(Act(no?.act.orEmpty(), on = !busy) { send(other) })
            else PageButton(Act(if (busy) "One moment…" else button, on = look.good == WordBook.COUNT && n == WordBook.COUNT && !busy) { send(use) })
        }
    }
}
