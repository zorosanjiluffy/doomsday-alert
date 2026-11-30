package com.doomsdaywatch.alert

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Rings the alarm when Instagram or X shows a notification from one of the watched Chennai
 * theatres about Doomsday or booking. Nothing is scraped and no login is used: the person follows
 * the theatres in their own Instagram / X app with the bell on, and this only reads those
 * notifications on the phone. Nothing leaves the phone.
 */
class SocialWatchService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            SocialWatch.check(this, sbn)
        } catch (e: Exception) {
            Log.w(DoomApp.TAG, "Social watch check failed", e)
        }
    }
}

object SocialWatch {
    class Theatre(val name: String, val instagram: String, val x: String?, val match: List<String>)

    /** Match words are compared with spaces, _ . @ # : - removed, in lower case. */
    val theatres = listOf(
        Theatre("Vettri Theatres", "vettritheatreschennai", "VettriTheatres", listOf("vettri", "rakeshgowthaman")),
        Theatre("Rakki Cinemas", "rakkicinemas", null, listOf("rakki")),
        Theatre("Varadaraja Cinemas", "varadarajacinemas", null, listOf("varadaraja", "varadharaja")),
        Theatre("Kamala Cinemas", "kamalacinemas", "kamala_cinemas", listOf("kamalacinema", "vishnukamal")),
        Theatre("Devi Cineplex", "devi_cinemas_", null, listOf("devicinemas", "devicineplex")),
        Theatre("Vetrivel Cinemas", "vetrivelancinemas", null, listOf("vetrivel")),
        Theatre("GK Cinemas", "gkcinemas", null, listOf("gkcinemas")),
        Theatre("Rohini Silver Screens", "rohinisilverscr", "RohiniSilverScr", listOf("rohinisilver", "revanthcharan")),
    )

    private val instagramApps = setOf("com.instagram.android", "com.instagram.lite")
    private val xApps = setOf("com.twitter.android", "com.twitter.android.lite")

    /** Doomsday or booking words, English and Tamil. */
    private val topicWords = listOf(
        "doomsday", "avenger", "marvel", "drdoom", "doctordoom",
        "booking", "booknow", "bookyour", "reservation", "ticket", "advance", "presale",
        "fdfs", "firstday", "firstshow", "1201", "12am", "midnight", "showtime", "showtiming",
        "டூம்ஸ்டே", "அவெஞ்சர்", "புக்கிங்", "டிக்கெட்", "முன்பதிவு",
    )

    /** Instagram often says only "x just posted a photo" with no caption. */
    private val captionlessPost = listOf("posted", "shared", "story", "reel", "live", "post")

    private fun norm(s: String) = s.lowercase().filterNot { it.isWhitespace() || it in "_.@#:-'’" }

    fun check(ctx: Context, sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        val isInsta = pkg in instagramApps
        if (!isInsta && pkg !in xApps) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val e = n.extras
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        val sub = e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val all = norm("$title $text $sub")
        if (all.isEmpty()) return

        val theatre = theatres.firstOrNull { t ->
            (t.match + norm(t.instagram) + listOfNotNull(t.x?.let(::norm))).any { it in all }
        } ?: return

        val onTopic = topicWords.any { it in all }
        // A bare "posted a photo / added to their story" has no caption to check, so a post from
        // a watched theatre counts too: missing a booking post is worse than one extra ring.
        val reaction = listOf("liked", "comment", "replied", "mentioned", "followed", "tagged").any { it in norm(text) }
        val bare = isInsta && !reaction && !text.contains(':') && text.length < 80 && captionlessPost.any { it in norm(text) }
        if (!onTopic && !bare) {
            Log.i(DoomApp.TAG, "Social: ${theatre.name} notification not about Doomsday, ignored")
            return
        }

        val app = if (isInsta) "Instagram" else "X"
        val url = if (isInsta || theatre.x == null) "https://www.instagram.com/${theatre.instagram}/" else "https://x.com/${theatre.x}"
        val body = listOf(title, text).filter { it.isNotBlank() }.joinToString(" · ").take(300)
        val id = "social-$pkg-" + Integer.toHexString(all.hashCode())
        Log.i(DoomApp.TAG, "Social: ${theatre.name} on $app → alarm")
        DoomMessagingService.deliver(
            ctx, id, "alarm",
            if (onTopic) "${theatre.name} posted about Doomsday on $app" else "${theatre.name} posted on $app — check for Doomsday",
            body, url,
        )
    }

    fun hasAccess(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners").orEmpty()
        val me = ComponentName(ctx, SocialWatchService::class.java)
        return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
    }
}
