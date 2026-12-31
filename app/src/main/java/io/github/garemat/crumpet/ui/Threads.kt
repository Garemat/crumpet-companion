package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.data.About
import io.github.garemat.crumpet.data.ChatLine
import io.github.garemat.crumpet.data.HistMsg
import io.github.garemat.crumpet.ui.components.find

/** Replies hang together in threads. The chat stays in the order things were said; this only works out what to show with it. */
object Threads {
    /** His answer to the user's message [to] (its [ChatLine.id]). */
    fun answered(lines: List<ChatLine>, text: String, to: Long?, row: Long, thread: Long, at: Long): List<ChatLine> {
        val asked = if (to == null) -1 else lines.indexOfLast { !it.fromCrumpet && it.id == to }
        val known = if (asked < 0) lines else lines.toMutableList().also { it[asked] = it[asked].copy(row = row, thread = thread) }
        return known + ChatLine(true, text, at = at, about = lines.getOrNull(asked)?.asAbout(), row = row, thread = thread)
    }

    /** The message to show above line [i] as what it replies to. His answers only have one if it isn't plain from what's right above them. */
    fun quoted(lines: List<ChatLine>, i: Int): About? {
        val line = lines[i]
        val about = line.about ?: return null
        if (!line.fromCrumpet) return about
        val asked = lines.subList(0, i).find(about)
        return about.takeIf { asked < 0 || lines.subList(asked + 1, i).any { !it.fromCrumpet || it.about != null && it.about != about } }
    }

    /** How many replies to show under line [i]: only under the end of the exchange a thread began with. */
    fun replies(lines: List<ChatLine>, i: Int): Int {
        val row = lines[i].row
        return if (row == 0L || lines.indexOfLast { it.row == row } != i) 0 else lines.count { it.thread == row && it.row != row }
    }

    /** What of thread [first] is in the chat already. */
    fun here(lines: List<ChatLine>, first: Long): List<ChatLine> = lines.filter { (it.thread == first || it.row == first) && it.live == null }

    /** The [whole] thread from the brain, with the pictures only this phone has, and anything said since. */
    fun whole(whole: List<HistMsg>, here: List<ChatLine>, time: (String?) -> Long): List<ChatLine> {
        val rows = whole.map { it.row }.toSet()
        return whole.map { m ->
            val his = m.role == "crumpet"
            here.find { it.row == m.row && it.fromCrumpet == his }
                ?: ChatLine(his, if (his) m.text else m.text.replace(PICTURES, " (picture)").trim(), m.source, at = time(m.ts), about = m.about, row = m.row, thread = m.thread)
        } + here.filter { it.row !in rows }
    }

    private val PICTURES = Regex("""\s*\[\+\d+ image\(s\)]""")
}
