package io.github.garemat.crumpet.notify

import android.app.KeyguardManager
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.push.Outgoing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** POST /notifications/<id>. [status]: ok | off | locked. */
@Serializable
data class NotificationAnswer(val status: String, val items: List<NotificationItem> = emptyList())

/** The same, for "messages": everything kept since a moment. [locked]: don't read these out loud. */
@Serializable
data class MessagesAnswer(val status: String, val locked: Boolean = false, val items: List<KeptMessage> = emptyList())

/** [text]: newest line last, chat lines as "Name: words", the user's own as "me: words". */
@Serializable
data class NotificationItem(val app: String, val title: String, val text: String, val at: Long)

/** Answers "what have I missed?" with what's in the shade at that moment, and keeps what comes in for two days
 *  (MessageStore) so it can be asked about after the notification has gone. Every app, except the ones left out. */
class NotificationReader : NotificationListenerService() {
    // One at a time, in order, and off the main thread.
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    override fun onListenerConnected() {
        live = this
        val waiting = runCatching { activeNotifications.orEmpty().toList() }.getOrDefault(emptyList())
        waiting.forEach(::keep)
    }

    override fun onListenerDisconnected() { live = null }

    override fun onNotificationPosted(sbn: StatusBarNotification?) { sbn?.let(::keep) }

    override fun onDestroy() {
        work.cancel()
        super.onDestroy()
    }

    private fun keep(s: StatusBarNotification) {
        if (isNoise(s) || isSummary(s)) return
        work.launch {
            runCatching {
                if (allowed(applicationContext, s.packageName, Prefs(applicationContext).notificationsLeftOut.first())) {
                    val messages = toMessages(applicationContext, s)
                    MessageStore.of(applicationContext).add(s.packageName, messages)
                    keepReply(s, messages)
                }
            }.onFailure { Log.w("NotificationReader", "a message wasn't kept", it) }
        }
    }

    private fun keepReply(s: StatusBarNotification, messages: List<KeptMessage>) {
        val said = messages.filter { it.who.isNotEmpty() }  // only chats: an email's reply box isn't this
        val last = said.lastOrNull() ?: return
        val box = Replies.boxOf(s.notification) ?: return
        replies.keep(Replies.Box(s.packageName, ReplyChat(last.app, last.chat, last.title, last.group, said.map { it.who }.distinct(), last.at), box))
    }

    companion object {
        private val replies = Replies()

        /** The chats that can be answered now. */
        suspend fun chats(context: Context): ChatsAnswer {
            if (!hasAccess(context) || live == null) return ChatsAnswer("off")
            val out = Prefs(context).notificationsLeftOut.first()
            return ChatsAnswer("ok", replies.all { allowed(context, it, out) })
        }

        /** Answer one, with words the user has said yes to. [what]: {key, to: the chat, words}. */
        suspend fun reply(context: Context, what: String): Boolean? {
            val message = Outgoing.read(what) ?: return false
            if (!hasAccess(context)) return false
            val out = Prefs(context).notificationsLeftOut.first()
            val box = replies.of(message.to) { allowed(context, it, out) } ?: return false
            if (!Outgoing.firstTime(context, "chat-${message.key}")) return null
            return Replies.send(context, box.action, message.words)
        }

        @Volatile private var live: NotificationReader? = null

        fun hasAccess(context: Context) =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        suspend fun read(context: Context): NotificationAnswer {
            val reader = live
            if (!hasAccess(context) || reader == null) return NotificationAnswer("off")
            val prefs = Prefs(context)
            val out = prefs.notificationsLeftOut.first()
            val locked = context.getSystemService(KeyguardManager::class.java).isDeviceLocked
            if (locked && !prefs.notificationsWhileLocked.first()) return NotificationAnswer("locked")
            val shade = runCatching { reader.activeNotifications.orEmpty().toList() }.getOrDefault(emptyList())
            // A group's summary repeats its children; keep it only when it's all there is.
            val grouped = shade.filterNot(::isSummary).map { it.groupKey }.toSet()
            return NotificationAnswer("ok", shade
                .filter { allowed(context, it.packageName, out) }
                .filterNot { isSummary(it) && it.groupKey in grouped }
                .filterNot(::isNoise)
                .mapNotNull { toItem(context, it) }
                .filterNot { NotificationPolicy.hasCode("${it.title} ${it.text}") }
                .sortedByDescending { it.at }
                .take(40))
        }

        /** What came in after [since], for the brain to look for plans in. [MessagesAnswer.locked] says whether it may be read out. */
        suspend fun messages(context: Context, since: Long): MessagesAnswer {
            if (!hasAccess(context)) return MessagesAnswer("off")
            val prefs = Prefs(context)
            val locked = context.getSystemService(KeyguardManager::class.java).isDeviceLocked && !prefs.notificationsWhileLocked.first()
            return MessagesAnswer("ok", locked, withContext(Dispatchers.IO) {
                MessageStore.of(context).run {
                    prefs.notificationsLeftOut.first().forEach(::forgetApp)
                    since(since)
                }
            })
        }

        /** By package and by name: a password app's package doesn't always say what it is. */
        private fun allowed(context: Context, pkg: String, out: Set<String>) =
            pkg !in out && NotificationPolicy.canOffer(context.packageName, pkg) && !NotificationPolicy.isSecret(label(context, pkg))

        private fun label(context: Context, pkg: String): String = runCatching {
            context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
        }.getOrDefault(pkg)

        private fun chatOf(s: StatusBarNotification) = runCatching {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(s.notification)
        }.getOrNull()

        /** Android leaves the sender out for the user's own; some apps put the user there instead. */
        private fun isMe(chat: NotificationCompat.MessagingStyle, m: NotificationCompat.MessagingStyle.Message): Boolean {
            val who = m.person ?: return true
            return who.key != null && who.key == chat.user.key
        }

        private fun titleOf(chat: NotificationCompat.MessagingStyle?, s: StatusBarNotification) = NotificationPolicy.plainTitle(
            (chat?.conversationTitle ?: s.notification.extras.getCharSequence(Notification.EXTRA_TITLE) ?: "").toString(),
        )

        /** The words, when it isn't a chat. */
        private fun plainText(s: StatusBarNotification): String {
            val x = s.notification.extras
            return x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.takeIf { it.isNotEmpty() }?.joinToString("\n")
                ?: (x.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: x.getCharSequence(Notification.EXTRA_TEXT) ?: "").toString()
        }

        private fun toMessages(context: Context, s: StatusBarNotification): List<KeptMessage> {
            val app = label(context, s.packageName).take(40)
            val chat = chatOf(s)
            val title = titleOf(chat, s).take(120)
            // The shortcut is the app's own id for the conversation: it stays when the chat is renamed.
            val id = "${s.packageName}|" + (s.notification.shortcutId?.takeIf { it.isNotBlank() } ?: title)
            val now = System.currentTimeMillis()
            fun message(who: String, whoId: String, text: String, at: Long) = KeptMessage(
                app, id.take(300), title, chat?.isGroupConversation == true, who.take(120), whoId.take(200), text.take(MAX_TEXT), at, now,
                chat?.user?.name?.toString().orEmpty().take(120),
            )
            val found = if (chat != null && chat.messages.isNotEmpty()) chat.messages.map { m ->
                val name = m.person?.name?.toString()
                message(if (isMe(chat, m)) "me" else name ?: title, m.person?.key ?: "", m.text?.toString().orEmpty(), m.timestamp)
            } else listOf(message("", "", plainText(s), s.postTime))
            return found.filter { it.text.isNotBlank() && !NotificationPolicy.hasCode("$title ${it.text}") }
        }

        private const val MAX_TEXT = 4000

        /** Apps the user can leave out: ones with an icon in the launcher, minus those never read. */
        fun choices(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }
                .filter { (pkg, label) ->
                    NotificationPolicy.canOffer(context.packageName, pkg) && !NotificationPolicy.isSecret(label)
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
            val chat = chatOf(s)
            val title = titleOf(chat, s)
            val text = if (chat != null && chat.messages.isNotEmpty()) {
                chat.messages.takeLast(25).joinToString("\n") { m ->
                    "${if (isMe(chat, m)) "me" else m.person?.name ?: title}: ${m.text.toString().replace('\n', ' ')}"
                }
            } else plainText(s)
            if (title.isBlank() && text.isBlank()) return null
            return NotificationItem(label(context, s.packageName).take(40), title.take(120), text.takeLast(MAX_TEXT), s.postTime)
        }
    }
}

object NotificationPolicy {
    private val CODE_WORD = Regex(
        """\b(code|otp|passcode|pin|verification|verify|2fa|one[- ]time|log ?in|sign ?in|authenticat\w*)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val CODE = Regex("""\b(\d{4,8}|\d{3}[- ]\d{3}|[A-Z]{1,3}-\d{4,8})\b""")

    /** Password and login-code apps: never read, whatever is picked. A bank's screen is private, but what it
     *  puts in a notification isn't (the user's call, 2026-12-26). */
    private val SECRET = listOf(
        "bitwarden", "vaultwarden", "onepassword", "1password", "agilebits", "lastpass", "dashlane", "keepass",
        "protonpass", "proton pass", "proton.android.pass", "authenticator", "authy", "aegis", "twofasapp", "2fas",
        "io.ente.auth", "ente auth", "callpod", "keeper", "enpass", "nordpass",
    )

    /** Left out until the user says otherwise: Signal is where they keep what's sensitive. */
    val LEFT_OUT = setOf("org.thoughtcrime.securesms", MOLLY)

    /** Signal under another name. It was missing from the first list, so one saved before then ([checked] = false) gets it too. */
    private const val MOLLY = "im.molly.app"
    fun leftOut(saved: Set<String>?, checked: Boolean): Set<String> = saved?.let { if (checked) it else it + MOLLY } ?: LEFT_OUT

    fun isSecret(name: String) = name.lowercase().let { n -> SECRET.any { it in n } }

    fun canOffer(own: String, pkg: String) = pkg != own && !isSecret(pkg) && !pkg.startsWith("io.github.garemat.crumpet")

    /** "Banjo Club (3 messages)" is still Banjo Club. */
    fun plainTitle(title: String) = title.replace(Regex("""\s*\(\d+ (new |unread )?messages?\)"""), "").trim()

    /** Login codes stay on the phone, whichever app they arrive in. */
    fun hasCode(text: String) = CODE_WORD.containsMatchIn(text) && CODE.containsMatchIn(text)
}
