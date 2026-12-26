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
    private const val LONGEST = 240

    fun read(root: AccessibilityNodeInfo): List<Item> = mutableListOf<Item>().also { walk(root, it, false) }.take(MOST)

    /** [spoken]: something further out has already said these words, as its own label. */
    private fun walk(node: AccessibilityNodeInfo, out: MutableList<Item>, spoken: Boolean) {
        if (!node.isVisibleToUser || out.size >= MOST) return
        val kind = when {
            node.isEditable -> "field"
            node.isCheckable && (node.isClickable || node.isCheckable && !spoken) -> "switch"
            node.isClickable -> "button"
            node.isScrollable -> "list"
            else -> "text"
        }
        val usable = kind == "field" || kind == "switch" || kind == "button"
        val own = own(node)
        val label = if (usable && own.isEmpty()) inside(node) else own
        if (usable || kind == "list" || (label.isNotEmpty() && !spoken)) {
            out += Item(node, label.take(LONGEST), kind, Rect().also { node.getBoundsInScreen(it) })
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, out, spoken || (usable && label.isNotEmpty())) }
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
