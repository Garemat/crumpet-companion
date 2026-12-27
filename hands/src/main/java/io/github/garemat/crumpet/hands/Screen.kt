package io.github.garemat.crumpet.hands

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

/** One thing on the screen that says something or can be used. */
class Item(val node: AccessibilityNodeInfo, val label: String, val kind: String, val box: Rect)

/** What an app shows, as a list: the words, and what can be pressed, filled in or scrolled. */
object Screen {
    private const val MOST = 160
    private const val MOST_WEB = 600
    private const val LONGEST = 240
    private const val LONGEST_WEB = 800  // a product, with its price at the end

    fun read(root: AccessibilityNodeInfo): List<Item> = mutableListOf<Item>().also { walk(root, it, false, MOST, false) }

    /** A web page, all of it and not just what's in view, and nothing of the browser round it: no address bar, no menu. */
    fun readPage(root: AccessibilityNodeInfo): List<Item>? = page(root)?.let { p -> mutableListOf<Item>().also { walk(p, it, false, MOST_WEB, true) } }

    /** One thing as it is now, to compare with how it was. */
    fun again(node: AccessibilityNodeInfo, web: Boolean): Item? = mutableListOf<Item>().also { walk(node, it, false, 1, web) }.firstOrNull()

    private fun page(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.className == "android.webkit.WebView") return node
        for (i in 0 until node.childCount) node.getChild(i)?.let(::page)?.let { return it }
        return null
    }

    /** [spoken]: something further out has already said these words, as its own label. */
    private fun walk(node: AccessibilityNodeInfo, out: MutableList<Item>, spoken: Boolean, most: Int, unseen: Boolean) {
        if (!(unseen || node.isVisibleToUser) || out.size >= most) return
        val kind = when {
            node.isEditable -> "field"
            node.isCheckable && (node.isClickable || node.isCheckable && !spoken) -> "switch"
            node.isClickable -> "button"
            node.isScrollable -> "list"
            else -> "text"
        }
        val longest = if (unseen) LONGEST_WEB else LONGEST
        val usable = kind == "field" || kind == "switch" || kind == "button"
        val own = own(node)
        val label = if (usable && own.isEmpty()) inside(node) else own
        if (usable || kind == "list" || (label.isNotEmpty() && !spoken)) {
            out += Item(node, label.take(longest), kind, Rect().also { node.getBoundsInScreen(it) })
        }
        // A website may make the whole page one button. Cut short, that hasn't said what's in it.
        val said = usable && label.isNotEmpty() && !(unseen && label.length > longest)
        for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, out, spoken || said, most, unseen) }
    }

    /** Its own words. A password is never read out, only that there is one. */
    private fun own(node: AccessibilityNodeInfo): String {
        if (node.isPassword) return listOfNotNull(node.hintText, node.contentDescription).firstOrNull()?.toString() ?: "Password"
        if (node.isEditable) {
            val name = node.hintText ?: node.contentDescription ?: node.labeledBy?.text ?: ""
            return name.toString().trim()
        }
        return listOf(node.text, node.contentDescription).firstOrNull { !it.isNullOrBlank() }?.toString()?.trim()?.replace('\n', ' ') ?: ""
    }

    private fun inside(node: AccessibilityNodeInfo): String {
        val said = mutableListOf<String>()
        fun go(n: AccessibilityNodeInfo) {
            for (i in 0 until n.childCount) n.getChild(i)?.takeIf { it.isVisibleToUser }?.let { c ->
                own(c).takeIf { it.isNotEmpty() && it !in said }?.let(said::add)
                if (!c.isClickable) go(c)
            }
        }
        go(node)
        return said.joinToString(", ")
    }

    private fun filled(node: AccessibilityNodeInfo): String = when {
        node.isPassword -> if (node.text.isNullOrEmpty()) "" else "(hidden)"
        node.isShowingHintText -> ""
        else -> node.text?.toString().orEmpty().take(LONGEST)
    }

    fun asJson(items: List<Item>): JSONArray = JSONArray().apply {
        items.forEachIndexed { n, item ->
            put(JSONObject().put("n", n).put("kind", item.kind).put("label", item.label)
                .put("box", JSONArray(listOf(item.box.left, item.box.top, item.box.right, item.box.bottom))).apply {
                if (item.kind == "field") put("text", filled(item.node)).put("secret", item.node.isPassword)
                if (item.kind == "switch") put("on", item.node.isChecked)
                if (item.node.isSelected) put("selected", true)
                if (!item.node.isEnabled) put("off", true)
                // What the app's maker calls it, for a button with no words on it.
                if (item.label.isEmpty()) item.node.viewIdResourceName?.substringAfter("/")?.let { put("id", it) }
            })
        }
    }
}
