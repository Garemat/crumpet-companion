package io.github.garemat.crumpet.audio

/** His words, in step with his voice. The brain sends each sentence with how much sound comes before it, usually well before it's heard. */
object Saying {
    data class Line(val text: String, val at: Long)

    private const val CHARS_PER_SECOND = 20  // a little quicker than he talks: words may be early, never missing
    private const val KEEP = 4

    private val replies = LinkedHashMap<String, List<Line>>()

    @Synchronized
    fun add(id: String, text: String, at: Long) {
        replies[id] = replies[id].orEmpty() + Line(text, at)
        while (replies.size > KEEP) replies.remove(replies.keys.first())
    }

    @Synchronized
    fun of(id: String): List<Line> = replies[id].orEmpty()

    /** The sentence he's on, as far as he's got: [position] is the sample being heard. */
    fun soFar(lines: List<Line>, position: Long, rate: Int): String {
        val line = lines.lastOrNull { it.at <= position } ?: return ""
        val chars = (position - line.at) * CHARS_PER_SECOND / rate
        if (chars >= line.text.length) return line.text
        val end = line.text.indexOf(' ', chars.toInt())  // the word he's in the middle of, whole
        return if (end < 0) line.text else line.text.substring(0, end)
    }
}
