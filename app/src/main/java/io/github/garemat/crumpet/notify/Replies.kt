package io.github.garemat.crumpet.notify

import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import kotlinx.serialization.Serializable

/** The answer to a "chats" action: the ones that can be answered. No message is in it. */
@Serializable
data class ChatsAnswer(val status: String, val items: List<ReplyChat> = emptyList())

/** [chat]: the same id as [KeptMessage.chat]. [who]: who has written there lately. */
@Serializable
data class ReplyChat(val app: String, val chat: String, val title: String, val group: Boolean, val who: List<String>, val at: Long)

/** The reply box of every chat that has written in the last two days. Android lets it be used after the notification itself has gone, as long as the
 *  app hasn't withdrawn it. Only in memory: a restart forgets them, and what's still in the shade comes back by itself. */
class Replies(private val now: () -> Long = System::currentTimeMillis) {
    class Box(val pkg: String, val chat: ReplyChat, val action: Notification.Action)

    private val boxes = LinkedHashMap<String, Box>()

    @Synchronized
    fun keep(box: Box) {
        val before = boxes.remove(box.chat.chat)?.chat
        // A later notification may only show the last to write, but the others are still in the chat.
        val who = (box.chat.who + before?.who.orEmpty()).distinct().take(30)
        boxes[box.chat.chat] = Box(box.pkg, box.chat.copy(who = who), box.action)
        while (boxes.size > MOST) boxes.remove(boxes.keys.first())
    }

    @Synchronized
    fun all(allowed: (String) -> Boolean): List<ReplyChat> {
        boxes.values.removeAll { now() - it.chat.at > MessageStore.KEEP_MS }
        return boxes.values.filter { allowed(it.pkg) }.map { it.chat }
    }

    @Synchronized
    fun of(chat: String, allowed: (String) -> Boolean): Box? = boxes[chat]?.takeIf { allowed(it.pkg) && now() - it.chat.at <= MessageStore.KEEP_MS }

    companion object {
        private const val MOST = 150

        /** The one that takes typed words, from the notification or the part of it meant for a watch, where some apps put it. */
        fun boxOf(n: Notification): Notification.Action? =
            (n.actions.orEmpty().toList() + Notification.WearableExtender(n).actions.orEmpty())
                .filter { a -> a.actionIntent != null && a.remoteInputs?.any { it.allowFreeFormInput } == true }
                .let { all -> all.firstOrNull { Build.VERSION.SDK_INT >= 28 && it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY } ?: all.firstOrNull() }

        /** Fill the box in and press send. True means the app took it; what it does next, it doesn't say. */
        fun send(context: Context, action: Notification.Action, words: String): Boolean {
            val intent = action.actionIntent
            if (Build.VERSION.SDK_INT >= 31) {
                if (intent.isActivity) return false  // it would open the app, not answer
                if (action.isAuthenticationRequired && context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return false
            }
            val inputs = action.remoteInputs ?: return false
            val filled = Intent().also { i ->
                RemoteInput.addResultsToIntent(inputs, i, Bundle().apply { inputs.filter { it.allowFreeFormInput }.forEach { putCharSequence(it.resultKey, words) } })
                if (Build.VERSION.SDK_INT >= 28) RemoteInput.setResultsSource(i, RemoteInput.SOURCE_FREE_FORM_INPUT)
            }
            return try {
                intent.send(context, 0, filled)
                true
            } catch (_: PendingIntent.CanceledException) {
                false
            }
        }
    }
}
