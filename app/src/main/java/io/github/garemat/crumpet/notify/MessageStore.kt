package io.github.garemat.crumpet.notify

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.serialization.Serializable
import java.io.File

/** One message as it arrived. [chat] and [whoId] stay the same when a chat or a person is renamed, if the app
 *  gives them; [whoId] is "" when it doesn't. [who] is "" for something that isn't a chat, "me" for the user; [me] is what the app calls them in this chat. */
@Serializable
data class KeptMessage(
    val app: String, val chat: String, val title: String, val group: Boolean,
    val who: String, val whoId: String, val text: String, val at: Long, val got: Long,
    val me: String = "",
)

/** What came in over the last two days, so a message can still be asked about once its notification is gone.
 *  Only on this phone, out of any backup, and only sent to the user's own brain when it asks. */
class MessageStore private constructor(context: Context) : SQLiteOpenHelper(
    context, File(context.noBackupFilesDir, "messages.db").path, null, 1,
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE kept (id INTEGER PRIMARY KEY, pkg TEXT, app TEXT, chat TEXT, title TEXT, grp INTEGER, " +
                "who TEXT, whoId TEXT, text TEXT, at INTEGER, got INTEGER, me TEXT)",
        )
        db.execSQL("CREATE INDEX kept_got ON kept (got)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit

    /** Apps post a chat's last few messages again with every new one, so only what's new is added. */
    @Synchronized
    fun add(pkg: String, messages: List<KeptMessage>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (m in messages) {
                // Something that isn't a chat is often posted again with a new time and the same words.
                val same = if (m.who.isEmpty()) "chat=? AND who=? AND text=?" else "chat=? AND who=? AND text=? AND at=${m.at}"
                val known = db.rawQuery("SELECT 1 FROM kept WHERE $same LIMIT 1", arrayOf(m.chat, m.who, m.text)).use { it.moveToFirst() }
                if (!known) db.insert("kept", null, ContentValues().apply {
                    put("pkg", pkg); put("app", m.app); put("chat", m.chat); put("title", m.title); put("grp", if (m.group) 1 else 0)
                    put("who", m.who); put("whoId", m.whoId); put("text", m.text); put("at", m.at); put("got", m.got); put("me", m.me)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        tidy()
    }

    /** Everything that came in after [since] and isn't too old to keep, oldest first; the newest if there's too much. */
    @Synchronized
    fun since(since: Long): List<KeptMessage> {
        tidy()
        return readableDatabase.rawQuery(
            "SELECT app, chat, title, grp, who, whoId, text, at, got, me FROM kept WHERE got > ? ORDER BY got DESC, id DESC LIMIT $MOST",
            arrayOf(since.toString()),
        ).use { c ->
            generateSequence { if (c.moveToNext()) c else null }.map {
                KeptMessage(
                    c.getString(0), c.getString(1), c.getString(2), c.getInt(3) == 1, c.getString(4), c.getString(5),
                    c.getString(6), c.getLong(7), c.getLong(8), c.getString(9) ?: "",
                )
            }.toList().reversed()
        }
    }

    @Synchronized
    fun forgetApp(pkg: String) { writableDatabase.delete("kept", "pkg=?", arrayOf(pkg)) }

    @Synchronized
    fun forgetAll() { writableDatabase.delete("kept", null, null) }

    private fun tidy() {
        val now = System.currentTimeMillis()
        // The second half is for a clock that was wrong and got put right.
        writableDatabase.delete("kept", "got < ? OR got > ?", arrayOf("${now - KEEP_MS}", "${now + 3_600_000}"))
    }

    companion object {
        const val KEEP_MS = 48L * 3_600_000
        private const val MOST = 600
        @Volatile private var one: MessageStore? = null
        fun of(context: Context): MessageStore =
            one ?: synchronized(this) { one ?: MessageStore(context.applicationContext).also { one = it } }
    }
}
