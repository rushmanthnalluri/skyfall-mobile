package dev.skyfall.portal.core

import dev.skyfall.portal.model.NodeCategory
import dev.skyfall.portal.model.UiBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeTreeExtractorTest {

    private class FakeNode(
        override val className: String,
        override val boundsInScreen: UiBounds,
        override val packageName: String = "com.example.app",
        override val resourceId: String = "",
        override val text: String = "",
        override val contentDescription: String = "",
        override val hintText: String = "",
        override val isClickable: Boolean = false,
        override val isLongClickable: Boolean = false,
        override val isCheckable: Boolean = false,
        override val isChecked: Boolean = false,
        override val isEditable: Boolean = false,
        override val isScrollable: Boolean = false,
        override val isFocusable: Boolean = false,
        override val isFocused: Boolean = false,
        override val isSelected: Boolean = false,
        override val isEnabled: Boolean = true,
        override val isVisibleToUser: Boolean = true,
        val childrenList: MutableList<FakeNode> = mutableListOf(),
    ) : NodeAdapter {
        override val identityToken: Any = this
        override val childCount: Int get() = childrenList.size
        override fun getChild(index: Int): NodeAdapter? = childrenList.getOrNull(index)
    }

    @Test
    fun `extract assigns sequential indices and clips bounds`() {
        val btn = FakeNode(
            className = "android.widget.Button",
            boundsInScreen = UiBounds(100, 200, 1200, 320),
            text = "Submit",
            isClickable = true,
        )
        val input = FakeNode(
            className = "android.widget.EditText",
            boundsInScreen = UiBounds(50, 50, 900, 150),
            hintText = "Email",
            isEditable = true,
            isFocusable = true,
            isFocused = true,
        )
        val tinyNoise = FakeNode(
            className = "android.view.View",
            boundsInScreen = UiBounds(0, 0, 2, 2),
            isClickable = true,
        )
        val root = FakeNode(
            className = "android.widget.FrameLayout",
            boundsInScreen = UiBounds(0, 0, 1080, 2400),
            childrenList = mutableListOf(input, btn, tinyNoise),
        )

        val extractor = NodeTreeExtractor()
        val result = extractor.extract(listOf(root), screenWidth = 1080, screenHeight = 2400, filterSmall = true)

        assertEquals(2, result.interactiveElements.size)
        assertEquals(0, result.interactiveElements[0].index)
        assertEquals(NodeCategory.EDITABLE, result.interactiveElements[0].category)
        assertEquals(1, result.interactiveElements[1].index)
        assertEquals(NodeCategory.CLICKABLE, result.interactiveElements[1].category)
        assertEquals(1080, result.interactiveElements[1].bounds.right)
        assertNotNull(result.focusedElement)
        assertEquals("Email", result.focusedElement?.hintText)
        assertFalse(result.truncated)

        val unfiltered = extractor.extract(listOf(root), screenWidth = 1080, screenHeight = 2400, filterSmall = false)
        assertEquals(3, unfiltered.interactiveElements.size)
    }

    @Test fun allFiveHudCategoriesHaveStableIndices() {
        val box = UiBounds(0,0,120,120)
        val nodes = listOf(
            FakeNode("Button",box,isClickable=true),
            FakeNode("CheckBox",box,isClickable=true,isCheckable=true),
            FakeNode("Input",box,isEditable=true,isFocusable=true),
            FakeNode("List",box,isScrollable=true),
            FakeNode("View",box,isFocusable=true),
        )
        val result = NodeTreeExtractor().extract(nodes,480,800).interactiveElements
        assertEquals(listOf(NodeCategory.CLICKABLE,NodeCategory.CHECKABLE,NodeCategory.EDITABLE,
            NodeCategory.SCROLLABLE,NodeCategory.FOCUSABLE),result.map { it.category })
        assertEquals((0..4).toList(),result.map { it.index })
    }

    @Test fun missingChildrenStillCountAgainstTheTraversalBudget() {
        val backing = FakeNode("List", UiBounds(0, 0, 300, 300))
        var reads = 0
        val root = object : NodeAdapter by backing {
            override val childCount: Int get() = 20
            override fun getChild(index: Int): NodeAdapter? {
                reads++
                return null
            }
        }
        val result = NodeTreeExtractor().extract(
            listOf(root), 500, 500, guard = TraversalSafetyGuard(maxChildReads = 3),
        )
        assertEquals(3, reads)
        assertEquals(1, result.visitedNodes)
        assertTrue(result.truncated)
        assertEquals("max_child_reads_exceeded", result.truncationReason)
    }

    @Test
    fun `guard prevents cyclic node infinite recursion and respects depth limit`() {
        val parent = FakeNode("android.widget.LinearLayout", UiBounds(0, 0, 500, 500))
        val child = FakeNode("android.widget.Button", UiBounds(10, 10, 200, 100), isClickable = true)
        parent.childrenList.add(child)
        child.childrenList.add(parent) // cycle back to parent

        val result = NodeTreeExtractor().extract(listOf(parent), 1080, 2400)
        assertEquals(1, result.interactiveElements.size)
        assertEquals(2, result.visitedNodes)

        val deepGuard = TraversalSafetyGuard(maxDepth = 0)
        val shallow = NodeTreeExtractor().extract(listOf(parent), 1080, 2400, guard = deepGuard)
        assertTrue(shallow.truncated)
        assertEquals("max_depth_exceeded", shallow.truncationReason)
    }
}
