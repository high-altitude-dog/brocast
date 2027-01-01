package org.beachsync.proto.ui

import org.beachsync.proto.BtcMap
import org.beachsync.proto.DesignStore
import org.beachsync.proto.EventStore
import org.beachsync.proto.GnssAb
import org.beachsync.proto.Handover
import org.beachsync.proto.HiddenStations
import org.beachsync.proto.MoveIn
import org.beachsync.proto.Identity
import org.beachsync.proto.OwnStation
import org.beachsync.proto.PearsEngine
import org.beachsync.proto.ReleaseNews
import org.beachsync.proto.SavedTests
import org.beachsync.proto.ShareStore
import org.beachsync.proto.StationList
import org.beachsync.proto.StationNames
import org.beachsync.proto.StopNews
import org.beachsync.proto.TestRun
import org.beachsync.proto.ui.look.CalNews
import org.beachsync.proto.ui.look.LookLayout
import org.beachsync.proto.ui.look.LookSettingsAt
import org.beachsync.proto.ui.look.NewLook

/**
 * Every object that holds something the screens watch, made before the first screen is drawn. Kotlin makes an object when it's first used. If a background
 * thread does that while Compose is drawing, Compose meets a state younger than the picture it's making and the app stops ("Reading a state that was created
 * after the snapshot was taken", seen on 26 Dec 2026 at a start, in [Identity]). simtest (testSharedStates) finds an object that's missing here.
 */
internal object SharedStates {
    private val all = listOf<Any>(
        ReleaseNews, StationList, HomeFlood, GnssAb, Goosebumps, OwnStation, PearsEngine, Identity, ReactPrefs, TestFeatures, TestRun, SavedTests, SeamPortal,
        ScreenPrefs, SyncNudge, JoinFlow, OrderNews, Notices, DefinitionsNav, ClockSheet, FloodPrefs, StationColour, HomeLayoutPrefs, QrScan, TestPages,
        HomeCards, StationQuiet, StationNames, NtpServersNav, StopNews, LeavesPhone, NewLook, LookLayout, SnapPrefs, FitHeights, ClockFaces, CalNews, EventDraft, EventStore, DesignStore, LookSettingsAt, Handover, HiddenStations, MoveIn, ShareStore, DayHere, BtcMap, CityPick, FireflyPick, KeetNow.chat, GlobePrefs,
    )

    /** Call on the main thread before setContent. Takes no time the second time. */
    fun ready() = all.size
}
