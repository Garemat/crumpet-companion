package io.github.garemat.crumpet.hands

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Browser
import android.text.InputType
import android.util.Base64
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.garemat.crumpet.assist.ScreenPolicy
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Uses one app at a time, as the brain says (crumpet/core/hands.py): what's on its screen, press this, fill in that.
 *
 *  It decides nothing, but it does refuse: every request names the app the job is for, and nothing is read or touched while
 *  anything else is in front. Banks and password apps never. What needs the user's yes is the brain's business.
 *
 *  Commands come over a socket on the phone itself, from adb only (its user is checked): no other app can use it, and it isn't on the network. */
class HandsService : AccessibilityService() {
    @Volatile private var server: LocalServerSocket? = null
    @Volatile private var moved = 0L          // when the screen last changed
    private var seen: List<Item> = emptyList()  // what the numbers in a request mean
    private var look = 0
    private var web = false                     // a web page in the browser, not an app

    override fun onServiceConnected() {
        if (server != null) return
        val s = LocalServerSocket(SOCKET).also { server = it }
        thread(name = "hands") {
            while (server === s) {
                val peer = runCatching { s.accept() }.getOrNull() ?: break
                // One at a time. A connection that dies must not take the service with it.
                runCatching { peer.use(::serve) }.onFailure { Log.w(TAG, "connection lost", it) }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) { moved = SystemClock.uptimeMillis() }

    override fun onInterrupt() {}

    override fun onDestroy() {
        val s = server
        server = null
        // Closing doesn't wake accept(); calling does.
        runCatching { LocalSocket().use { it.connect(android.net.LocalSocketAddress(SOCKET)) } }
        runCatching { s?.close() }
        super.onDestroy()
    }

    private fun serve(peer: LocalSocket) {
        if (peer.peerCredentials.uid !in ALLOWED) return
        val out = peer.outputStream.bufferedWriter()
        peer.inputStream.bufferedReader().forEachLine { line ->
            val said = runCatching { answer(JSONObject(line)) }
                .getOrElse { JSONObject().put("error", "${it.javaClass.simpleName}: ${it.message}") }
            out.write(said.toString() + "\n")
            out.flush()
        }
    }

    private fun answer(ask: JSONObject): JSONObject {
        val app = ask.getString("app")
        if (ScreenPolicy.isBlocked(app)) return JSONObject().put("error", "never in that app")
        val act = ask.getString("do")
        web = ask.optString("site").isNotEmpty()
        if (act == "open") return open(app, ask.optString("site"))
        val root = front(app) ?: return elsewhere()
        when (act) {
            "look" -> return screen(app)
            "picture" -> return picture(app)
            // A spot on the picture, for what the app leaves out of its list. The brain has judged it; here, only that nothing moved since.
            "tap" -> {
                if (ask.optInt("look") != look || Screen.asJson(Screen.read(root)).toString() != Screen.asJson(seen).toString()) return problem(CHANGED)
                if (covered(ask.getInt("x"), ask.getInt("y"))) return problem("the keyboard is over that; scroll, or go back to put it away")
                if (!touch(ask.getInt("x").toFloat(), ask.getInt("y").toFloat())) return problem("it wouldn't be tapped")
            }
            // Into whatever has the cursor, which may not be in the list either.
            "write" -> {
                val editor = inputMethod?.currentInputEditorInfo
                val pen = inputMethod?.currentInputConnection
                if (editor == null || pen == null || editor.packageName != app) return problem("there's no cursor anywhere, so that isn't somewhere to type")
                if (secret(editor.inputType)) return problem("never a password")
                pen.deleteSurroundingText(MOST_WORDS, MOST_WORDS)
                pen.commitText(ask.getString("text"), 1, null)
            }
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "scroll" -> {
                val list = pick(ask) ?: scrollable(root) ?: return problem("nothing here scrolls")
                val way = if (ask.optBoolean("up")) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                if (!list.performAction(way)) return problem("it doesn't scroll any further")
            }
            "press" -> {
                val node = pick(ask) ?: return problem(CHANGED)
                if (!node.isEnabled) return problem("that's greyed out")
                if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK) && !touch(node)) return problem("it wouldn't be pressed")
            }
            "type" -> {
                val node = pick(ask) ?: return problem(CHANGED)
                if (!node.isEditable) return problem("that isn't somewhere to type")
                if (node.isPassword) return problem("never a password")
                val words = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, ask.getString("text")) }
                node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, words)) return problem("it wouldn't take the words")
            }
            else -> return problem("no such thing: $act")
        }
        settle()
        return screen(app)
    }

    private fun problem(what: String) = JSONObject().put("error", what)

    /** The thing they mean: number [n] of look [look], still there and still saying the same. Otherwise nothing is touched. */
    private fun pick(ask: JSONObject): AccessibilityNodeInfo? {
        val item = seen.getOrNull(ask.optInt("n", -1)) ?: return null
        if (ask.optInt("look") != look || !item.node.refresh() || !(web || item.node.isVisibleToUser)) return null
        val now = Screen.again(item.node, web) ?: return null
        return item.node.takeIf { now.label == item.label && now.kind == item.kind }
    }

    private fun scrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) node.getChild(i)?.let(::scrollable)?.let { return it }
        return null
    }

    /** The app's own window, only if it's the one in front. The keyboard and the system's bars don't count. */
    private fun front(app: String): AccessibilityNodeInfo? {
        val top = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.maxByOrNull { it.layer }
        return top?.root?.takeIf { it.packageName == app }
    }

    private fun elsewhere(): JSONObject {
        val top = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.maxByOrNull { it.layer }
        return JSONObject().put("elsewhere", top?.root?.packageName ?: "")
    }

    private fun screen(app: String): JSONObject {
        val root = front(app) ?: return elsewhere()
        seen = (if (web) Screen.readPage(root) else Screen.read(root)) ?: return problem("there's no page there")
        look++
        return JSONObject().put("look", look).put("items", Screen.asJson(seen))
    }

    /** [site]: a page to open, in a browser. */
    private fun open(app: String, site: String): JSONObject {
        val start = if (site.isEmpty()) packageManager.getLaunchIntentForPackage(app)?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK) else
            Intent(Intent.ACTION_VIEW, Uri.parse(site)).setPackage(app).putExtra(Browser.EXTRA_APPLICATION_ID, packageName)  // in the same tab each time
        startActivity(start?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return problem("that app isn't on this phone"))
        val end = SystemClock.uptimeMillis() + 10_000
        while (front(app) == null && SystemClock.uptimeMillis() < end) SystemClock.sleep(100)
        settle()
        return screen(app)
    }

    /** Until the screen has been still for a moment. Something always moving (a clock, an advert) doesn't hold it up for long. */
    private fun settle() {
        val began = SystemClock.uptimeMillis()
        SystemClock.sleep(150)
        while (SystemClock.uptimeMillis() - maxOf(moved, began) < STILL && SystemClock.uptimeMillis() - began < LONGEST) SystemClock.sleep(50)
    }

    /** For something that looks like a button but doesn't answer to being pressed as one. */
    private fun touch(node: AccessibilityNodeInfo): Boolean {
        val box = android.graphics.Rect().also { node.getBoundsInScreen(it) }
        return !box.isEmpty && !covered(box.centerX(), box.centerY()) && touch(box.exactCenterX(), box.exactCenterY())
    }

    /** A picture is of the app alone, so it shows what's under the keyboard, and a tap there would type. */
    private fun covered(x: Int, y: Int) = windows.any { w ->
        w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && android.graphics.Rect().also { w.getBoundsInScreen(it) }.contains(x, y)
    }

    private fun secret(type: Int): Boolean {
        val kind = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> kind == InputType.TYPE_TEXT_VARIATION_PASSWORD || kind == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                kind == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> kind == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /** The app's own window and nothing else that's on screen. Half size: enough to read, and quicker to look at. */
    private fun picture(app: String): JSONObject {
        val window = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.maxByOrNull { it.layer } ?: return elsewhere()
        if (window.root?.packageName != app) return elsewhere()
        val at = android.graphics.Rect().also { window.getBoundsInScreen(it) }
        val got = CompletableFuture<ScreenshotResult?>()
        takeScreenshotOfWindow(window.id, Runnable::run, object : TakeScreenshotCallback {
            override fun onSuccess(shot: ScreenshotResult) { got.complete(shot) }
            override fun onFailure(why: Int) { got.complete(null) }
        })
        val shot = got.get(5, TimeUnit.SECONDS) ?: return problem("the app doesn't allow pictures of its screen")
        val full = shot.hardwareBuffer.use { Bitmap.wrapHardwareBuffer(it, shot.colorSpace)!!.copy(Bitmap.Config.ARGB_8888, false) }
        val small = Bitmap.createScaledBitmap(full, full.width / SCALE, full.height / SCALE, true)
        val jpeg = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        return JSONObject().put("jpeg", Base64.encodeToString(jpeg, Base64.NO_WRAP)).put("scale", SCALE).put("left", at.left).put("top", at.top)
    }

    private fun touch(x: Float, y: Float): Boolean {
        val at = Path().apply { moveTo(x, y) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(at, 0, 60)).build(), null, null)
    }

    private companion object {
        const val TAG = "Hands"
        const val SOCKET = "crumpet-hands"
        const val CHANGED = "the screen has changed since; look again"
        const val STILL = 400L
        const val LONGEST = 4_000L
        const val SCALE = 2
        const val MOST_WORDS = 5_000
        val ALLOWED = setOf(0, 2000)  // root and adb's own user
    }
}
