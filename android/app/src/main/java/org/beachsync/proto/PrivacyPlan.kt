package org.beachsync.proto

/*
 * "What leaves this phone" (R15): who sees what, said from the phone's own settings, so it can't promise more than is true at the moment.
 * Plain Kotlin, tested in simtest; ui/LeavesPhone.kt shows it. Add a row here with every new thing that sends or asks for something.
 */

/** [news]: whose news, null when it's off. [timeEveryMin] 0: only when needed. [ownStation]: this phone's station that others can hear, or null. [car]: this Brocast can show itself in a car. [map]: the BTC Map tile is on. */
class Leaving(
    val connected: Int, val counted: Boolean, val showCountry: Boolean, val standIns: Boolean, val news: String?, val timeEveryMin: Int, val timeServers: Int,
    val reactions: Boolean, val ownStation: String?, val party: Boolean, val satellites: Boolean, val name: String?, val car: Boolean = false, val map: Boolean = false,
)

/** [now]: how it stands at the moment, in a word or two. [on] false: nothing goes there now. */
class LeaveRow(val who: String, val now: String, val what: String, val on: Boolean = true)

object PrivacyPlan {
    const val INTRO = "Brocast has no account, no adverts and nobody who follows what you do. But music that phones pass to each other has to come from somewhere, and whoever you connect to sees your internet address. It shows roughly which town you’re in and which provider you use."

    /** Who sees the phone's internet address. */
    fun seen(f: Leaving): List<LeaveRow> = listOf(
        LeaveRow("Other listeners’ phones", if (f.connected == 0) "None now" else "${f.connected} now",
            "Phones pass the music on, so the ones you’re connected to see your address, which sets you have, your version of Brocast and whether you’re on mobile data. They see ${f.name?.let { "the name $it" } ?: "a three-word name"}, not who you are.", f.connected > 0),
        LeaveRow("The public directory", if (f.counted) "You’re listed" else "Not listed",
            if (f.counted) "Computers all over the world help phones find each other. Your address is listed there, so that other listeners can reach you. To be left out, turn off Be counted as a listener."
            else "Computers all over the world help phones find each other. Your address isn’t listed, but the ones this phone asks still see it.", f.counted),
        LeaveRow("Time servers", if (f.timeEveryMin > 0) "Every ${f.timeEveryMin} min" else "When needed", "${f.timeServers} public clocks. Each sees your address and that it was asked the time, nothing about music."),
        LeaveRow("Stand-in servers", if (!f.standIns) "Off" else if (f.counted) "When needed" else "Off, you aren’t counted",
            if (f.standIns && f.counted) "When no phone nearby has a piece of music, it comes from a public server. That server sees your address and which piece." else "Music comes only from phones and the station.", f.standIns && f.counted),
        LeaveRow("News", f.news ?: "Off", if (f.news != null) "The bulletin comes straight from ${f.news}, which sees your address, as with any podcast." else "Nothing is fetched.", f.news != null),
        LeaveRow("BTC Map", if (f.map) "While you look at it" else "Off", if (f.map) "btcmap.org and OpenStreetMap see your address and which places you tap and which area the map shows, which is where you are to within a few streets. They don’t get your exact position." else "Its map is fetched only once you turn it on.", f.map),
    )

    /** What others get because of something the listener did or chose. */
    fun sent(f: Leaving): List<LeaveRow> = listOf(
        LeaveRow("Reactions", if (f.reactions) "On" else "Off", if (f.reactions) "Each one goes to everybody listening, with your three-word name." else "None are sent.", f.reactions),
        LeaveRow("Your country", if (f.showCountry) "Shown" else "Not shown", if (f.showCountry) "Phones you connect to may show its flag. They work it out from your address." else "Phones you connect to are asked not to show it.", f.showCountry),
        LeaveRow("Your station", f.ownStation ?: "None", if (f.ownStation != null) "Its name, its sets and what you wrote about it are public. Phones that have them keep them. Only a co-host you add yourself can publish on it too." else "If you start one, its name and sets are public.", f.ownStation != null),
        LeaveRow("Phones beside you", if (f.party) "In a party" else "Not in a party", if (f.party) "Phones here on the same Wi-Fi see this phone’s model, what it plays through and how exact its clock is." else "In a party or a speaker test, phones on the same Wi-Fi see this phone’s model and how exact its clock is.", f.party),
        LeaveRow("The station’s chat", "Passed on", "What was said in the station’s Keet room goes from phone to phone, like the music. Nobody hears that you read it. To write, you open Keet, where people in the room see your address."),
        LeaveRow("The time", "When asked", "A phone you’re connected to may ask this one for the time. The answer says how exact it is and which time servers it came from."),
        LeaveRow("Beat corrections and reports", "When you send one", "“The beat is wrong here” goes to the station. So does a report that Brocast stopped, once you’ve read it and send it. The station keeps it without your name."),
    ) + if (!f.car) emptyList() else listOf(
        LeaveRow("Your car", "When you connect it", "Through Android Auto, the car’s screen shows your stations, what’s playing and its picture. Android Auto is made by Google, so what it does with them is up to Google."),
    )

    /** What never goes anywhere. */
    fun kept(f: Leaving): List<LeaveRow> = listOf(
        LeaveRow("Where you are", if (f.satellites) "Used here" else "Not used",
            if (f.satellites) "Satellites give the time, and with it a position. It sets the sun, the moon, the city by the clock and the order of the time servers on this phone, and ${if (f.map) "is never sent itself, but BTC Map asks for the map around it and keeps that on this phone for a while" else "is never sent or written down"}. Android may ask the phone’s maker for satellite data by itself." else "Satellites are off, so Brocast doesn’t ask where you are.", f.satellites),
        LeaveRow("The microphone", "Only in a test", "It listens for clicks in a calibration test, or for noise while a name is made. The sound is never kept or sent.", false),
        LeaveRow("The camera", "Only when you scan", "It reads a code, or a dark picture’s noise while a name is made. No picture is kept or sent.", false),
        LeaveRow("Your events", "On this phone", "They stay here, with the photo you add to one, your designs, and where you posted them. The place and the photo go only where you post or print them yourself.", false),
        LeaveRow("What you’ve played", "On this phone", "Stations you’ve had, goosebumps, tests and settings stay here, until you share one.", false),
    )
}
