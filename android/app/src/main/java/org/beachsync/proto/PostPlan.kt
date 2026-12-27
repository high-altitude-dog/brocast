package org.beachsync.proto

/*
 * Posting an event's picture: which apps, the shape each wants, what's copied for it, and which of its screens to open. Brocast only hands the picture over:
 * no account, no app id, nothing sent by Brocast. Plain Kotlin, tested in simtest; ui/EventPages.kt shows it.
 */

/** [copies]: the words go to the clipboard first, as these apps drop words that come with a picture. [packages]: the first that's here is used. [screen]: the simple name of the class to open. */
enum class PostTarget(val label: String, val app: String, val what: String, val shape: PosterShape, val copies: Boolean, val packages: List<String>, val screen: String? = null) {
    INSTAGRAM_STORY("Instagram story", "Instagram", "The tall picture", PosterShape.STORY, false, listOf("com.instagram.android"), "StoryShareHandlerActivity"),
    INSTAGRAM_POST("Instagram post", "Instagram", "The picture, with the words copied", PosterShape.POST, true, listOf("com.instagram.android"), "ShareHandlerActivity"),
    TIKTOK("TikTok", "TikTok", "The tall picture, with the words copied", PosterShape.STORY, true, listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill")),
    FACEBOOK("Facebook", "Facebook", "The picture, with the words copied", PosterShape.POST, true, listOf("com.facebook.katana", "com.facebook.lite")),
    REDDIT("Reddit", "Reddit", "The picture, with the words copied", PosterShape.POST, true, listOf("com.reddit.frontpage")),
}

/** Sites with a form of their own to fill in. [how]: what to do there first. */
enum class PostForm(val label: String, val site: String, val url: String, val how: String = "Start a new event there, and paste these in.") {
    MEETUP("Meetup", "Meetup", "https://www.meetup.com/"),
    NOMADS("Nomads.com", "Nomads.com", "https://nomads.com/meetups", "Tap Host a meetup there. It asks you to connect Telegram first."),
    FACEBOOK_EVENT("Facebook event", "Facebook", "https://www.facebook.com/events/create/"),
}

object PostPlan {
    const val PRESS = "You press Post yourself. Brocast can’t see whether you did."
    const val ABSENT = "Not on this phone"
    const val COPIED = "The words are copied. Paste them under the picture."
    const val TITLE_MAX = 300

    /** A screen of another app that takes a picture. */
    data class Screen(val app: String, val name: String)

    /** Where the picture goes: the app and, if it has the wanted one, its screen; null if the app isn't here. [taking]: every screen here that takes a picture. [here]: the packages that are here. */
    fun choose(t: PostTarget, taking: List<Screen>, here: Set<String>): Pair<String, String?>? {
        val app = t.packages.firstOrNull { p -> p in here && taking.any { it.app == p } } ?: t.packages.firstOrNull { it in here } ?: return null
        return app to t.screen?.let { want -> taking.firstOrNull { it.app == app && it.name.substringAfterLast('.') == want }?.name }
    }

    /** One line for Reddit, which wants a title with a picture. */
    fun title(p: Poster): String {
        val t = listOf(PosterPlan.big(p), PosterPlan.under(p).takeIf { p.title.isNotBlank() }.orEmpty(), "${p.day}, ${p.hour}", p.place.trim()).filter { it.isNotBlank() }.joinToString(" · ")
        return EventPlan.typed(t, TITLE_MAX)
    }

    /** What a site's own form asks for, in its order. */
    fun fields(p: Poster) = listOf("Name" to PosterPlan.big(p), "When" to "${p.day}, ${p.hour}", "Place" to p.place.trim(), "Description" to PosterPlan.about(p))
}
