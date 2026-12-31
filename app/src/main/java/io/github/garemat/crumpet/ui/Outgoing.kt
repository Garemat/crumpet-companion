package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.data.About
import io.github.garemat.crumpet.data.ChatLine
import io.github.garemat.crumpet.data.QueuedMsg

/** The user's typed messages on their way to the brain: marked as waiting until it says it has them. */
object Outgoing {
    /** He has message [id]. [again]: he had it before the connection dropped, so what came on reconnecting shows it already. */
    fun received(lines: List<ChatLine>, id: Long, words: String?, again: Boolean, about: About? = null): List<ChatLine> = when {
        again -> lines.filterNot { it.id == id && it.pending }
        lines.any { it.id == id } -> lines.map { if (it.id == id) it.copy(pending = false) else it }
        words != null -> lines + ChatLine(false, words, id = id, about = about)
        else -> lines
    }

    /** The brain's history replaces what's [shown], which can't include what he hasn't had. Lines still marked as waiting
     *  stay even if they've just left the outbox: their `received` is right behind. */
    fun afterHistory(history: List<ChatLine>, shown: List<ChatLine>, queued: List<QueuedMsg>): List<ChatLine> {
        val waiting = shown.filter { it.pending }
        val known = waiting.map { it.id }.toSet()
        return history + (waiting + queued.filter { it.id !in known }.map { ChatLine(false, it.text, id = it.id, pending = true, about = it.about) }).sortedBy { it.id }
    }
}
