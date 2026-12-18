package dev.skyfall.portal.model

import org.json.JSONArray
import org.json.JSONObject

enum class NodeCategory {
    CLICKABLE,
    EDITABLE,
    SCROLLABLE,
    CHECKABLE,
    FOCUSABLE,
    TEXT,
}

data class UiBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = left + width / 2
    val centerY: Int get() = top + height / 2
    val area: Long get() = width.toLong() * height.toLong()
    val isValid: Boolean get() = right > left && bottom > top

    fun clipTo(maxWidth: Int, maxHeight: Int): UiBounds {
        val l = left.coerceIn(0, maxWidth)
        val t = top.coerceIn(0, maxHeight)
        val r = right.coerceIn(0, maxWidth)
        val b = bottom.coerceIn(0, maxHeight)
        return UiBounds(l, t, r, b)
    }

    fun toJsonArray(): JSONArray = JSONArray().apply {
        put(left)
        put(top)
        put(right)
        put(bottom)
    }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("left", left)
        put("top", top)
        put("right", right)
        put("bottom", bottom)
        put("width", width)
        put("height", height)
        put("centerX", centerX)
        put("centerY", centerY)
    }
}

data class UiNodeElement(
    val index: Int?,
    val className: String,
    val packageName: String,
    val resourceId: String,
    val text: String,
    val contentDescription: String,
    val hintText: String,
    val bounds: UiBounds,
    val clickable: Boolean,
    val longClickable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val focusable: Boolean,
    val focused: Boolean,
    val selected: Boolean,
    val enabled: Boolean,
    val visibleToUser: Boolean,
    val category: NodeCategory,
    val children: List<UiNodeElement> = emptyList(),
    val password: Boolean = false,
) {
    val isInteractive: Boolean
        get() = clickable || longClickable || checkable || editable || scrollable || focusable

    fun toCompactJson(): JSONObject = JSONObject().apply {
        if (index != null) put("index", index)
        put("className", shortClassName())
        put("resourceId", resourceId)
        put("text", text)
        put("contentDescription", contentDescription)
        put("bounds", bounds.toJsonArray())
        put("center", JSONArray().put(bounds.centerX).put(bounds.centerY))
        put("category", category.name.lowercase())
        put("clickable", clickable)
        put("editable", editable)
        put("scrollable", scrollable)
        put("checkable", checkable)
        if (checked) put("checked", true)
        if (focused) put("focused", true)
        if (!enabled) put("enabled", false)
    }

    fun toFullJson(includeChildren: Boolean = true): JSONObject = JSONObject().apply {
        if (index != null) put("index", index)
        put("className", className)
        put("packageName", packageName)
        put("resourceId", resourceId)
        put("text", text)
        put("contentDescription", contentDescription)
        put("hintText", hintText)
        put("bounds", bounds.toJsonObject())
        put("boundsArray", bounds.toJsonArray())
        put("category", category.name.lowercase())
        put("clickable", clickable)
        put("longClickable", longClickable)
        put("checkable", checkable)
        put("checked", checked)
        put("editable", editable)
        put("scrollable", scrollable)
        put("focusable", focusable)
        put("focused", focused)
        put("selected", selected)
        put("enabled", enabled)
        put("visibleToUser", visibleToUser)
        if (includeChildren) {
            val arr = JSONArray()
            for (child in children) {
                arr.put(child.toFullJson(true))
            }
            put("children", arr)
        }
    }

    private fun shortClassName(): String {
        val lastDot = className.lastIndexOf('.')
        return if (lastDot >= 0 && lastDot < className.length - 1) {
            className.substring(lastDot + 1)
        } else {
            className
        }
    }
}
