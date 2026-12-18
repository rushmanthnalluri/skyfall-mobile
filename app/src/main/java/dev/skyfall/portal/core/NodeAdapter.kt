package dev.skyfall.portal.core

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import dev.skyfall.portal.model.UiBounds

/**
 * Abstraction over Android AccessibilityNodeInfo so tree extraction logic can be
 * thoroughly tested on the JVM without requiring a live AccessibilityService.
 */
interface NodeAdapter {
    val identityToken: Any
    val password: Boolean get() = false
    val className: String
    val packageName: String
    val resourceId: String
    val text: String
    val contentDescription: String
    val hintText: String
    val boundsInScreen: UiBounds
    val isClickable: Boolean
    val isLongClickable: Boolean
    val isCheckable: Boolean
    val isChecked: Boolean
    val isEditable: Boolean
    val isScrollable: Boolean
    val isFocusable: Boolean
    val isFocused: Boolean
    val isSelected: Boolean
    val isEnabled: Boolean
    val isVisibleToUser: Boolean
    val childCount: Int
    fun getChild(index: Int): NodeAdapter?
}

class AccessibilityNodeAdapter(
    private val node: AccessibilityNodeInfo,
) : NodeAdapter {

    override val identityToken: Any get() = node
    override val password: Boolean get() = node.isPassword
    override val className: String get() = node.className?.toString().orEmpty()
    override val packageName: String get() = node.packageName?.toString().orEmpty()
    override val resourceId: String get() = node.viewIdResourceName.orEmpty()
    override val text: String get() = if (password) "" else node.text?.toString().orEmpty()
    override val contentDescription: String get() = node.contentDescription?.toString().orEmpty()
    override val hintText: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString().orEmpty()
        } else {
            ""
        }

    override val boundsInScreen: UiBounds
        get() {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            return UiBounds(rect.left, rect.top, rect.right, rect.bottom)
        }

    override val isClickable: Boolean get() = node.isClickable
    override val isLongClickable: Boolean get() = node.isLongClickable
    override val isCheckable: Boolean get() = node.isCheckable
    override val isChecked: Boolean get() = node.isChecked
    override val isEditable: Boolean get() = node.isEditable
    override val isScrollable: Boolean get() = node.isScrollable
    override val isFocusable: Boolean get() = node.isFocusable
    override val isFocused: Boolean get() = node.isFocused
    override val isSelected: Boolean get() = node.isSelected
    override val isEnabled: Boolean get() = node.isEnabled
    override val isVisibleToUser: Boolean get() = node.isVisibleToUser
    override val childCount: Int get() = node.childCount

    override fun getChild(index: Int): NodeAdapter? {
        val child = runCatching { node.getChild(index) }.getOrNull() ?: return null
        return AccessibilityNodeAdapter(child)
    }
}
