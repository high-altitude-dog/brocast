package org.beachsync.proto.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.Listening

/** Where somebody was in the cards, for as long as the same set is on: back from a photo or from Pass it on, the same card shows. */
private object RectanglesPlace { var during = 0L; var id: String? = null }

/**
 * Kept's cards, one set on each, with a screen of their own (user, 1 Jan 2027): in the order they play, from the set that is on. A swipe sideways goes to the next card (up and down stays Home's),
 * and a tap opens and closes a card as it does on Kept.
 */
@Composable
internal fun JumboRectangles(l: Listening, openSetList: () -> Unit, openArtist: (String) -> Unit, passOn: (String) -> Unit) {
    val lib = l.lib; val kept = rememberKept(l); val infos = rememberKeptInfos(lib, kept)
    val order = remember(lib?.editions, lib?.dMs, l.boot / 2_000_000_000L) { lib?.let { runningOrder(it.editions, it.dMs, l.utc) } }
    val now = order?.now; val slots = order?.let { listOfNotNull(it.now) + it.next }.orEmpty()
    val starts = HashMap<String, Long>(); for (s in slots) starts.putIfAbsent(s.item.id, s.startNs)
    val byId = kept.associateBy { it.id }; val cards = JumboPlan.rectangles(slots.map { it.item.id }, kept.map { it.id }).mapNotNull { byId[it] }
    if (lib == null || cards.isEmpty()) { Jumbo(JumboPlan.RECT_NAME, "No sets yet", "a set shows here once it's on this phone", openSetList, "open the set list") { c -> JumboNobody(c) }; return }
    val nowNs = now?.startNs ?: 0L
    val pager = rememberPagerState(if (RectanglesPlace.during == nowNs) cards.indexOfFirst { it.id == RectanglesPlace.id }.coerceAtLeast(0) else 0) { cards.size }
    var open by remember { mutableStateOf<String?>(null) }
    // Another set is on: back to it, unless a card is open and being read.
    var was by remember { mutableLongStateOf(nowNs) }
    LaunchedEffect(nowNs) { if (nowNs != was) { was = nowNs; if (open == null) pager.scrollToPage(0) } }
    val at = pager.currentPage.coerceIn(cards.indices); val card = cards[at]; val from = starts[card.id]
    LaunchedEffect(card.id, nowNs) { RectanglesPlace.during = nowNs; RectanglesPlace.id = card.id }
    val first = slots.firstOrNull { it !== now && it.item.id in byId }?.item?.id; val missing = starts.keys.count { it !in byId }
    Jumbo(JumboPlan.RECT_NAME, if (card.id == now?.item?.id) "On now" else if (from == null) "Not today" else if (card.id == first) "Up next, ${hmOf(from)}" else "Plays at ${hmOf(from)}",
        "${at + 1} of ${cards.size}, in the order they play" + if (missing > 0) "; $missing more not on this phone yet" else "", openSetList, "open the set list", foot = { FootText("Swipe left for the next set, right for the one before. Tap a card to open or close it.") }) { c ->
        HorizontalPager(pager, Modifier.fillMaxWidth().height(c.high).padding(top = c.top, bottom = c.bottom), contentPadding = PaddingValues(start = c.start, end = c.end + if (cards.size > 1) 22.dp else 0.dp), pageSpacing = 10.dp, key = { cards[it].id }) { n ->
            val i = cards[n]
            Box(Modifier.fillMaxSize().padding(vertical = 6.dp), Alignment.Center) {
                // The card's name belongs to the card, not to the screen it stands on.
                Box(Modifier.noHigher()) { CompositionLocalProvider(LocalRoom provides null) { KeptCard(lib, i, infos[i.id], i.id == l.playing?.first?.id, true, open == i.id, { open = if (open == i.id) null else i.id }, openArtist, passOn) } }
            }
        }
    }
}
