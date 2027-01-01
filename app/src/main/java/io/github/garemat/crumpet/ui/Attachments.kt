package io.github.garemat.crumpet.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import io.github.garemat.crumpet.data.HistMsg
import io.github.garemat.crumpet.data.SentImage
import java.io.File
import java.io.InputStream
import java.util.UUID

/** Something on its way to the brain: copied out of wherever it was picked from, so it's sent as it was then. */
class Upload(val name: String, val mime: String, val file: File) {
    val isPicture get() = mime.startsWith("image/")
}

/** What the user sends with a message. */
object Attachments {
    const val MOST = 10
    const val EACH_MB = 60L  // the brain takes 64 in one file
    const val ALL_MB = 120L

    class No(message: String) : Exception(message)

    /** Add what was just picked to what's waiting: no doubles, and [MOST] at the most. */
    fun <T> add(waiting: List<T>, picked: List<T>): List<T> = (waiting + picked).distinct().take(MOST)

    fun name(ctx: Context, uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: "file"

    fun isPicture(ctx: Context, uri: Uri): Boolean = runCatching { ctx.contentResolver.getType(uri) }.getOrNull().orEmpty().startsWith("image/")

    /** Copy them all, or none: [No] says why. Pictures are kept, for the chat to show; the rest are for sending only. */
    fun take(ctx: Context, uris: List<Uri>): List<Upload> {
        val done = mutableListOf<Upload>()
        try {
            var room = ALL_MB shl 20
            for (uri in uris) {
                val name = name(ctx, uri)
                val mime = runCatching { ctx.contentResolver.getType(uri) }.getOrNull() ?: "application/octet-stream"
                val picture = mime.startsWith("image/")
                val dir = (if (picture) File(ctx.filesDir, "sent") else File(ctx.cacheDir, "sending")).apply { mkdirs() }
                val upload = Upload(name, mime, File(dir, UUID.randomUUID().toString() + if (picture) ".img" else ""))
                done += upload
                val fits = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { copy(it, upload.file, minOf(room, EACH_MB shl 20)) } }
                    .getOrElse { throw No("I couldn't read $name, so nothing has been sent. Take it off and try again.") }
                if (!fits) throw No("That's too big to send: $EACH_MB MB a file and $ALL_MB MB a message is the most I can take. Nothing has been sent.")
                room -= upload.file.length()
            }
            return done
        } catch (e: No) {
            done.forEach { it.file.delete() }
            throw e
        }
    }

    /** False if there's more of it than [most]. */
    internal fun copy(from: InputStream, to: File, most: Long): Boolean {
        val piece = ByteArray(64 * 1024)
        var left = most
        to.outputStream().use { out ->
            var n = from.read(piece)
            while (n >= 0) {
                left -= n
                if (left < 0) return false
                out.write(piece, 0, n)
                n = from.read(piece)
            }
        }
        return true
    }

    /** What the chat shows for a message with these files: the pictures are there to see, the rest by name. */
    fun shown(caption: String, files: List<String>): String = (listOf(caption) + files.map { "📎 $it" }).filter { it.isNotBlank() }.joinToString("\n")

    /** How the brain notes down a message that had only pictures with it. */
    fun marker(caption: String, pictures: Int): String = "$caption [+$pictures image(s)]".trim()

    /** What this phone kept of message [m], taken out of [sent]. By the brain's number for it, or by its words if the answer never came. */
    fun kept(sent: MutableList<SentImage>, m: HistMsg): SentImage? {
        if (m.role == "crumpet") return null
        var i = sent.indexOfFirst { it.row != 0L && it.row == m.row }
        if (i < 0) i = sent.indexOfFirst { it.row == 0L && it.marker.isNotEmpty() && it.marker == m.text }
        return if (i < 0) null else sent.removeAt(i)
    }
}
