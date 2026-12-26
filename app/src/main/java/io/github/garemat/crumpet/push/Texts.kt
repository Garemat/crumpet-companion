package io.github.garemat.crumpet.push

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The answer to a "contacts" action. [status]: ok | off (not allowed, or there's nothing to send with). */
@Serializable
data class ContactsAnswer(val status: String, val items: List<ContactNumber> = emptyList())

@Serializable
data class ContactNumber(val name: String, val number: String, val kind: String)

/** [key]: one attempt at one text. The same one is never sent twice. */
@Serializable
data class Outgoing(val key: String, val to: String, val words: String) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val KEYS = "sent"

        fun read(what: String): Outgoing? =
            runCatching { json.decodeFromString<Outgoing>(what) }.getOrNull()?.takeIf { it.to.isNotBlank() && it.words.isNotBlank() }

        /** Written down before it's sent, so a repeat can't go even if the app dies in between. */
        @Synchronized
        fun firstTime(context: Context, key: String): Boolean {
            val saved = context.getSharedPreferences("texts", Context.MODE_PRIVATE)
            val before = saved.getString(KEYS, "").orEmpty().split(",").filter { it.isNotEmpty() }
            if (key in before) return false
            return saved.edit().putString(KEYS, (before + key).takeLast(200).joinToString(",")).commit()
        }
    }
}

/** Texts from the user's own number. The brain only asks for one once they've said yes to those very words (brain: core/texts.py). */
object Texts {
    val PERMISSIONS = arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS)
    private const val TIMEOUT_MS = 30_000L

    fun possible(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    fun allowed(context: Context) =
        PERMISSIONS.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** Numbers for a name, or the start of one. Their main number first. */
    suspend fun contacts(context: Context, name: String): ContactsAnswer = withContext(Dispatchers.IO) {
        if (!possible(context) || !allowed(context)) return@withContext ContactsAnswer("off")
        if (name.none { it.isLetter() }) return@withContext ContactsAnswer("ok")  // Android would look numbers up too
        val found = mutableListOf<ContactNumber>()
        context.contentResolver.query(
            Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(name.trim())),
            arrayOf(Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER, Phone.TYPE), null, null,
            "${Phone.IS_SUPER_PRIMARY} DESC, ${Phone.IS_PRIMARY} DESC, ${Phone.DISPLAY_NAME_PRIMARY}",
        )?.use { c ->
            while (c.moveToNext() && found.size < 30) {
                val mobile = c.getInt(2) in setOf(Phone.TYPE_MOBILE, Phone.TYPE_WORK_MOBILE)
                found += ContactNumber(c.getString(0).orEmpty(), c.getString(1).orEmpty(), if (mobile) "mobile" else "other")
            }
        }
        ContactsAnswer("ok", found)
    }

    /** True once the network has taken it, false if it hasn't gone, null when there's no telling. */
    suspend fun send(context: Context, what: String): Boolean? {
        val text = Outgoing.read(what) ?: return false
        if (!possible(context) || !allowed(context)) return false
        val sms = manager(context) ?: return false
        if (!Outgoing.firstTime(context, text.key)) return null

        val parts = sms.divideMessage(text.words)
        val results = parts.map { CompletableDeferred<Boolean>() }
        val action = "${context.packageName}.TEXT_SENT.${text.key}"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                results.getOrNull(intent.getIntExtra(PART, -1))?.complete(resultCode == Activity.RESULT_OK)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val told = parts.indices.map { n ->
                PendingIntent.getBroadcast(
                    context, n, Intent(action).setPackage(context.packageName).putExtra(PART, n),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
                )
            }
            try {
                sms.sendMultipartTextMessage(text.to, null, parts, ArrayList(told), null)
            } catch (_: Exception) {
                return false
            }
            return verdict(withTimeoutOrNull(TIMEOUT_MS) { results.map { it.await() } })
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

    /** Some of a long one going counts as neither. */
    internal fun verdict(parts: List<Boolean>?): Boolean? = when {
        parts == null -> null
        parts.all { it } -> true
        parts.none { it } -> false
        else -> null
    }

    private fun manager(context: Context): SmsManager? =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)
        else @Suppress("DEPRECATION") SmsManager.getDefault()

    private const val PART = "part"
}
