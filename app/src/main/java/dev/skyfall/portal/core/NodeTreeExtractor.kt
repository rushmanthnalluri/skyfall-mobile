package dev.skyfall.portal.core

import dev.skyfall.portal.model.NodeCategory
import dev.skyfall.portal.model.UiBounds
import dev.skyfall.portal.model.UiNodeElement

data class ExtractedTreeResult(
    val roots: List<UiNodeElement>,
    val interactiveElements: List<UiNodeElement>,
    val focusedElement: UiNodeElement?,
    val visitedNodes: Int,
    val truncated: Boolean,
    val truncationReason: String?,
)

/**
 * Traverses one or more UI window roots, clips element coordinates to screen bounds,
 * filters invisible or degenerate views, and assigns sequential overlay indices to
 * interactive elements.
 */
class NodeTreeExtractor(
    private val minAreaFraction: Double = DEFAULT_MIN_AREA_FRACTION,
) {
    fun extract(
        roots: List<NodeAdapter>,
        screenWidth: Int,
        screenHeight: Int,
        filterSmall: Boolean = true,
        guard: TraversalSafetyGuard = TraversalSafetyGuard(),
    ): ExtractedTreeResult {
        val interactive = mutableListOf<UiNodeElement>()
        var nextIndex = 0
        var focused: UiNodeElement? = null
        val screenArea = screenWidth.toLong() * screenHeight.toLong()

        fun resolveCategory(node: NodeAdapter): NodeCategory = when {
            node.isEditable -> NodeCategory.EDITABLE
            node.isCheckable -> NodeCategory.CHECKABLE
            node.isScrollable -> NodeCategory.SCROLLABLE
            node.isClickable || node.isLongClickable -> NodeCategory.CLICKABLE
            node.isFocusable -> NodeCategory.FOCUSABLE
            else -> NodeCategory.TEXT
        }

        fun visit(node: NodeAdapter, depth: Int): UiNodeElement? {
            if (!guard.canVisit(node.identityToken, depth)) return null

            val children = mutableListOf<UiNodeElement>()
            for (i in 0 until node.childCount) {
                if (!guard.canReadChild()) break
                val child = node.getChild(i) ?: continue
                visit(child, depth + 1)?.let { children.add(it) }
            }

            val rawBounds = node.boundsInScreen
            val clipped = if (screenWidth > 0 && screenHeight > 0) {
                rawBounds.clipTo(screenWidth, screenHeight)
            } else {
                rawBounds
            }

            val visible = node.isVisibleToUser && clipped.isValid
            val isTiny = filterSmall && screenArea > 0 &&
                (clipped.area.toDouble() / screenArea.toDouble()) < minAreaFraction

            val isInteractiveCandidate = visible && !isTiny && node.isEnabled && (
                node.isClickable ||
                    node.isLongClickable ||
                    node.isCheckable ||
                    node.isEditable ||
                    node.isScrollable ||
                    node.isFocusable
                )

            val hasMeaningfulContent = node.text.isNotBlank() ||
                node.contentDescription.isNotBlank() ||
                node.hintText.isNotBlank()

            if (!visible && children.isEmpty()) {
                return null
            }

            val assignedIndex = if (isInteractiveCandidate && !isNoiseContainer(node, hasMeaningfulContent)) {
                nextIndex++
            } else {
                null
            }

            val element = UiNodeElement(
                index = assignedIndex,
                className = node.className,
                packageName = node.packageName,
                resourceId = node.resourceId,
                text = node.text,
                contentDescription = node.contentDescription,
                hintText = node.hintText,
                bounds = clipped,
                clickable = node.isClickable,
                longClickable = node.isLongClickable,
                checkable = node.isCheckable,
                checked = node.isChecked,
                editable = node.isEditable,
                scrollable = node.isScrollable,
                focusable = node.isFocusable,
                focused = node.isFocused,
                selected = node.isSelected,
                enabled = node.isEnabled,
                visibleToUser = visible,
                category = resolveCategory(node),
                children = children,
                password = node.password,
            )

            if (assignedIndex != null) {
                interactive.add(element)
            }
            if (focused == null && node.isFocused && visible) {
                focused = element
            }
            return element
        }

        val parsedRoots = roots.mapNotNull { visit(it, 0) }
        return ExtractedTreeResult(
            roots = parsedRoots,
            interactiveElements = interactive,
            focusedElement = focused,
            visitedNodes = guard.visitCount,
            truncated = guard.truncated,
            truncationReason = guard.truncationReason,
        )
    }

    /**
     * Suppresses full-screen layout wrappers that are marked focusable/clickable only by
     * framework containers without text, description, resource ID, or direct scrollability.
     */
    private fun isNoiseContainer(node: NodeAdapter, hasText: Boolean): Boolean {
        if (node.isEditable || node.isCheckable || node.isScrollable || node.isClickable) {
            return false
        }
        return node.isFocusable && !hasText && node.resourceId.isBlank() && node.childCount > 0
    }

    companion object {
        const val DEFAULT_MIN_AREA_FRACTION = 0.0005
    }
}
