package io.github.garemat.crumpet.notify

import android.app.KeyguardManager
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.garemat.crumpet.assist.ScreenPolicy
import io.github.garemat.crumpet.data.Prefs
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable

/** POST /notifications/<id>. [status]: ok | off | noapps | locked. */
@Serializable
data class NotificationAnswer(val status: String, val items: List<NotificationItem> = emptyList())

/** [text]: newest line last, chat lines as "Name: words", the user's own as "me: words". */
@Serializable
data class NotificationItem(val app: String, val title: String, val text: String, val at: Long)

/** Answers "what have I missed?" with what's in the shade at that moment, from the apps the user
 *  picked. Nothing is collected or kept: this service does nothing until the brain asks. */
class NotificationReader : NotificationListenerService() {
    override fun onListenerConnected() { live = this }
    override fun onListenerDisconnected() { live = null }

    companion object {
        @Volatile private var live: NotificationReader? = null

        fun hasAccess(context: Context) =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        suspend fun read(context: Context): NotificationAnswer {
            val reader = live
            if (!hasAccess(context) || reader == null) return NotificationAnswer("off")
            val prefs = Prefs(context)
            val chosen = prefs.notificationApps.first()
            if (chosen.isEmpty()) return NotificationAnswer("noapps")
            val locked = context.getSystemService(KeyguardManager::class.java).isDeviceLocked
            if (locked && !prefs.notificationsWhileLocked.first()) return NotificationAnswer("locked")
            val shade = runCatching { reader.activeNotifications.orEmpty().toList() }.getOrDefault(emptyList())
            // A group's summary repeats its children; keep it only when it's all there is.
            val grouped = shade.filterNot(::isSummary).map { it.groupKey }.toSet()
            return NotificationAnswer("ok", shade
                .filter { it.packageName in chosen && NotificationPolicy.canOffer(context.packageName, it.packageName) }
                .filterNot { isSummary(it) && it.groupKey in grouped }
                .filterNot(::isNoise)
                .mapNotNull { toItem(context, it) }
                .filterNot { NotificationPolicy.hasCode("${it.title} ${it.text}") }
                .sortedByDescending { it.at }
                .take(40))
        }

        /** Apps the user can pick from: ones with an icon in the launcher, minus the private ones. */
        fun choices(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }
                .filter { (pkg, label) ->
                    NotificationPolicy.canOffer(context.packageName, pkg) && !ScreenPolicy.isBlocked(label)
                }
                .sortedBy { it.second.lowercase() }
        }

        fun component(context: Context) = ComponentName(context, NotificationReader::class.java)

        private fun isSummary(s: StatusBarNotification) =
            s.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0

        private fun isNoise(s: StatusBarNotification): Boolean {
            val n = s.notification
            return s.isOngoing || n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0 ||
                n.visibility == Notification.VISIBILITY_SECRET ||
                n.category in setOf(
                    Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE,
                    Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SYSTEM,
                )
        }

        private fun toItem(context: Context, s: StatusBarNotification): NotificationItem? {
            val x = s.notification.extras
            val chat = runCatching {
                NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(s.notification)
            }.getOrNull()
            val title = chat?.conversationTitle ?: x.getCharSequence(Notification.EXTRA_TITLE) ?: ""
            val text = if (chat != null && chat.messages.isNotEmpty()) {
                chat.messages.takeLast(10).joinToString("\n") { m ->
                    "${m.person?.name ?: "me"}: ${m.text.toString().replace('\n', ' ')}"
                }
            } else {
                val lines = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                lines?.takeIf { it.isNotEmpty() }?.joinToString("\n")
                    ?: (x.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: x.getCharSequence(Notification.EXTRA_TEXT) ?: "").toString()
            }
            if (title.isBlank() && text.isBlank()) return null
            val pm = context.packageManager
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(s.packageName, 0)).toString()
            }.getOrDefault(s.packageName)
            return NotificationItem(label.take(40), title.toString().take(120), text.takeLast(1200), s.postTime)
        }
    }
}

object NotificationPolicy {
    private val CODE_WORD = Regex(
        """\b(code|otp|passcode|pin|verification|verify|2fa|one[- ]time|log ?in|sign ?in|authenticat\w*)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val CODE = Regex("""\b(\d{4,8}|\d{3}[- ]\d{3}|[A-Z]{1,3}-\d{4,8})\b""")

    fun canOffer(own: String, pkg: String) = pkg != own && !ScreenPolicy.isBlocked(pkg) &&
        !pkg.startsWith("io.github.garemat.crumpet")

    /** Login codes stay on the phone, whichever app they arrive in. */
    fun hasCode(text: String) = CODE_WORD.containsMatchIn(text) && CODE.containsMatchIn(text)
}
