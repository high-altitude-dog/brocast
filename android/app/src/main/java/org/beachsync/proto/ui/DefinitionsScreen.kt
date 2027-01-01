package org.beachsync.proto.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background as bg
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.beachsync.proto.NameTag

/** Opens [DefinitionsScreen] over Settings (same pattern as [NtpServersNav]), so no MainActivity wiring is needed. */
object DefinitionsNav {
    var open by mutableStateOf(false)
}

/** A term and its one- or two-sentence plain-English meaning, as this app uses it. */
data class Definition(val term: String, val meaning: String)

/** The glossary. Kept alphabetical by term when shown. Sources: docs/design.md "Clocks and terms", docs/nym.md and the code comments. */
val DEFINITIONS: List<Definition> = listOf(
    Definition("Bar and beat", "A beat is one pulse of the music; a bar is a group of beats, usually four, and the bar's first beat is beat 1. The beat counter flashes on beat 1 if you allow it."),
    Definition("Buffer", "Music already downloaded to your phone ahead of the moment it plays, so a weak connection doesn't interrupt it."),
    Definition("Clock check", "A test that GPS time and internet time agree. If they differ by more than internet time's own error (and 50 ms), the check fails and Brocast follows internet time until it passes."),
    Definition("Clock source (Satellites, Internet, Nearby, Hold)", "Where this phone gets the true time. Brocast picks the one with the smallest uncertainty. Nearby is time borrowed from a Brocast phone on the same Wi-Fi; Hold keeps the last good time going."),
    Definition("Crossover", "The pitch where music is split between low sound for the Woofer and the rest for the other speakers."),
    Definition("Derived nym", "Your nym worked out from your secret key. It is never sent anywhere and cannot be shuffled."),
    Definition("Drift (ppm)", "How fast a clock runs fast or slow, in parts per million. 80 ppm is about 4.8 ms gained or lost per minute."),
    Definition("Earcup test", "A measurement that plays a sound and listens for it with the phone's microphone held to the earcup, to find how late your headphones play."),
    Definition("Edition and set", "A set is one DJ's mix. An edition is one scheduled showing of the station's programme, which starts at a fixed time for everyone."),
    Definition("Flow time (flowtime)", "Brocast's best answer to \"what time is it, really?\", aiming to match UK national atomic time. Every phone plays the same music at the same flow time."),
    Definition("Flowtime offset", "How far this phone's flow time is from the time it would otherwise use. Brocast closes small offsets quietly by nudging the playback speed."),
    Definition("GPS / GNSS", "Satellite navigation systems (GPS and others like Galileo). Brocast uses only their clock signal, and your position stays on this phone."),
    Definition("Heard time", "The moment a sound actually reaches your ear: when it leaves the phone, plus your headphone lag."),
    Definition("Hold time (holdover)", "Running on the last good time when satellites and the internet are lost. The uncertainty grows the longer it lasts."),
    Definition("Kept", "Sets saved on this phone so you can play them again later. In the beta every set is kept."),
    Definition("Limiter / protection", "A safety stage that stops the Woofer's loudest low sound from distorting or harming a small speaker."),
    Definition("Mesh and relay", "Phones passing music and time to each other directly (mesh). A relay forwards that traffic when two phones cannot reach each other, without being able to read it."),
    Definition("Nudge", "A tiny change of playback speed, at most 0.1%, that closes a timing gap without an audible jump. You can also nudge your own headphone delay by ear."),
    Definition("NTP", "Network Time Protocol: asking servers on the internet what time it is, then allowing for how long the answer took."),
    Definition("Nym", "The nickname-like name other listeners see for you, made from your key rather than from your real name: something you do, a colour and a dog breed. A station's is a colour, a fruit and an animal."),
    Definition("Output latency (lag)", "How long sound takes to reach your ear after the phone sends it. Bluetooth headphones add the most."),
    Definition("Pears and Hyperswarm", "Pears is the peer-to-peer toolkit Brocast uses; Hyperswarm is the part that lets listeners find each other without a central server."),
    Definition("Privacy mode", "Turns satellites off so Brocast uses internet time instead. Your position is not used either way."),
    Definition("Satellites used", "How many satellites the GPS chip is currently using to work out the time."),
    Definition("Station", "The broadcaster that plays the programme everyone hears. Listeners also pass it on to each other, so you can keep listening if the station drops out."),
    Definition("Stems and visuals 2.0", "Stems are a track's separate parts, such as drums and bass, that the visualiser reacts to. Visuals 2.0 is the newer visualiser built on them."),
    Definition("Stereo pair", "Two phones playing one song, one as the Left channel and one as the Right. Each plays its own channel on its own; they need no link."),
    Definition("Stratum 1", "A time server that is wired straight to an atomic or GPS clock, rather than copying another server. Brocast asks only these."),
    Definition("Swarm", "The group of listeners connected to each other around the same station."),
    Definition("Uncertainty (±)", "How far off a time could be, as a safe bound. \"±3 ms\" means the true time is very probably within 3 thousandths of a second."),
    Definition("Woofer", "A phone set to play only the low bass, for stereo and bass setups. It is the third role after Left and Right."),
)

/** Settings > Definitions: a short plain-English glossary. Each term is a heading for TalkBack; the box filters by term or words in the meaning. */
@Composable
fun DefinitionsScreen(back: () -> Unit) {
    Named(NameTag.DEFINITIONS)
    BackHandler(onBack = back)
    var query by remember { mutableStateOf("") }
    val q = query.trim()
    val shown = DEFINITIONS.sortedBy { it.term.lowercase() }.filter { q.isEmpty() || it.term.contains(q, true) || it.meaning.contains(q, true) }
    Column(
        Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(top = Tokens.Space.screenPaddingTop.dp, start = Tokens.Space.screenPaddingSide.dp, end = Tokens.Space.screenPaddingSide.dp, bottom = Tokens.Space.screenPaddingBottom.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ScreenHeader("Definitions", back)
        Card(NameTag.IN_DEFINITIONS_SEARCH) {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                BasicTextField(
                    query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics { contentDescription = "Search definitions" },
                    textStyle = Tokens.Text.body.style(), singleLine = true, cursorBrush = SolidColor(Ink.accent),
                    decorationBox = { inner -> if (query.isEmpty()) BasicText("Search definitions", style = Tokens.Text.body.style(Ink.textSecondary)); inner() },
                )
            }
        }
        if (shown.isEmpty()) BasicText("Nothing matches \"$q\"", Modifier.padding(top = 8.dp), Tokens.Text.small.style(Ink.textSecondary))
        for (d in shown) Card(NameTag.IN_DEFINITIONS_ONE_WORD) {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(d.term, Modifier.semantics { heading() }, Tokens.Text.bodyStrong.style())
                BasicText(d.meaning, style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
    }
}
