package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.data.About
import io.github.garemat.crumpet.data.ChatLine

/** A voice turn in the chat while it's going on: what he heard, then his answer as he says it. */
object LiveChat {
    /** [words] still being said, as a last line, until the brain has the whole of it and sends its own. */
    fun withHearing(lines: List<ChatLine>, words: String): List<ChatLine> =
        if (words.isBlank() || lines.lastOrNull()?.let { it.live != null && !it.fromCrumpet } == true) lines
        else lines + ChatLine(false, words, live = HEARING)

    /** The end of what's being said, for somewhere small. */
    fun tail(words: String, most: Int = 140): String =
        if (words.length <= most) words else "…" + words.takeLast(most).substringAfter(' ')

    const val HEARING = "hearing"

    fun add(lines: List<ChatLine>, id: String, user: String?, reply: String?, source: String?): List<ChatLine> {
        var out = lines
        if (!user.isNullOrBlank()) {
            // Asked again with a screenshot, it's the same question under a new id.
            out = out.filterNot { it.live != null && !it.fromCrumpet && it.text == user } + ChatLine(false, user, source, live = id)
        }
        if (!reply.isNullOrBlank()) {
            val said = ChatLine(true, reply, source, live = id)
            val at = out.indexOfFirst { it.live == id && it.fromCrumpet }
            out = if (at < 0) out + said else out.toMutableList().also { it[at] = said }
        }
        return out
    }

    /** The turn is over: the real lines take the live ones' place, even if the next turn has already begun. */
    fun finish(lines: List<ChatLine>, id: String?, user: String?, reply: String?, source: String?,
               about: About? = null, at: Long = 0L, row: Long = 0L, thread: Long = 0L, to: Long? = null): List<ChatLine> {
        val real = listOfNotNull(
            user?.takeIf { it.isNotBlank() }?.let { ChatLine(false, it, source, id = to ?: 0L, at = at, about = about, row = row, thread = thread) },
            reply?.takeIf { it.isNotBlank() }?.let { ChatLine(true, it, source, at = at, row = row, thread = thread) },
        )
        val at = if (id == null) -1 else lines.indexOfFirst { it.live == id }
        if (at < 0) return lines + real
        return lines.take(at) + real + lines.drop(at).filter { it.live != id }
    }
}
