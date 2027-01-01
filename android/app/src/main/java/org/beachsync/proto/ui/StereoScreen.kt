package org.beachsync.proto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.beachsync.proto.NameTag

/**
 * Stereo pair (hand-off 15): one phone plays Left and the other Right. Both phones already follow flowtime, so this only picks the channel.
 * No pairing (user, 4 Nov): each phone plays its own side against flowtime, so the partner card and stereo-image bar are not needed.
 */
@Composable
fun StereoScreen(state: BenchState, actions: BenchActions, openBassEq: () -> Unit = {}, back: () -> Unit) {
    Named(NameTag.PLAYS)
    val ui = rememberChannelUi()
    val out = actions.output()
    val running = state.session != null
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(top = Tokens.Space.screenPaddingTop.dp, start = Tokens.Space.screenPaddingSide.dp, end = Tokens.Space.screenPaddingSide.dp, bottom = Tokens.Space.screenPaddingBottom.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ScreenHeader("Stereo pair", back)
            BasicText("Two phones make stereo: one plays Left, the other Right. Both are already on the same clock. Woofer turns a phone into the bass for a speaker.", style = Tokens.Text.body.style(Ink.textSecondary))
            Card(NameTag.IN_STEREO_PAIR_THIS_PHONE_PLAYS) {
                BasicText("THIS PHONE PLAYS", style = Tokens.Text.cardLabel.style())
                // Hand-off 78: the same four tiles as the picker on Now playing.
                ChannelTiles(ui, state, actions)
                BasicText(
                    when {
                        running -> "Changes at once, while the music plays. Back to Stereo every app start; also changeable from Now playing by holding the channel chip for 2 s."
                        else -> "Used from the next Play. Back to Stereo every app start."
                    },
                    style = Tokens.Text.small.style(Ink.textSecondary),
                )
            }
            if (out.external) Card(NameTag.IN_STEREO_PAIR_BASS) {
                Column(Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button) { ui.bass = true }, Arrangement.Center) {
                    BasicText("Woofer · bass settings", style = Tokens.Text.bodyStrong.style())
                    val p = state.woofer
                    BasicText("Crossover ${p.crossoverHz} Hz · level ${if (p.levelDb > 0) "+" else ""}${p.levelDb} dB" + if (p.flip) " · polarity flipped" else "", style = Tokens.Text.small.style(Ink.textSecondary))
                }
                Column(Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = openBassEq), Arrangement.Center) {
                    BasicText("Bass equaliser ›", style = Tokens.Text.bodyStrong.style())
                    BasicText("Preset ${state.woofer.preset}" + if (state.woofer.bypass) " · bypassed (classic)" else "", style = Tokens.Text.small.style(Ink.text))
                    BasicText(org.beachsync.proto.WooferParams.describe(state.woofer.preset), style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
            Card(NameTag.IN_STEREO_PAIR_NO_PAIRING_NEEDED) {
                BasicText("NO PAIRING NEEDED", style = Tokens.Text.cardLabel.style())
                BasicText("Each phone plays its own side against flowtime, so the two stay together without a link between them. Set one phone to Left and the other to Right.", style = Tokens.Text.small.style(Ink.textSecondary))
            }
            Card(NameTag.IN_STEREO_PAIR_SET_UP) {
                BasicText("SET UP", style = Tokens.Text.cardLabel.style())
                BasicText("Stand the phones at the same height, facing you, 1 to 2 m apart. The same model matches best; otherwise run the earcup test on each phone's speaker first.", style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
        ChannelOverlays(ui, state, actions)
    }
}
