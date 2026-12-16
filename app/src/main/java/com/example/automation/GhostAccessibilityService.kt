package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "GhostAccessibility"

data class AccessibleUiNode(
    val badgeNumber: Int,
    val text: String,
    val contentDescription: String,
    val className: String,
    val clickable: Boolean,
    val editable: Boolean,
    val bounds: Rect
) {
    val displayLabel: String
        get() = text.ifBlank { contentDescription }.ifBlank { className.substringAfterLast('.') }
}

class GhostAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        refreshScreenNodes()
        Log.d(TAG, "GHOST Accessibility Service connected.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        _lastScreenEventTimestamp.value = System.currentTimeMillis()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            refreshScreenNodes()
        }
    }

    override fun onInterrupt() {
        _automationRunning.value = false
    }

    override fun onDestroy() {
        instance = null
        _isConnected.value = false
        _automationRunning.value = false
        super.onDestroy()
    }

    fun refreshScreenNodes(): List<AccessibleUiNode> {
        val root = rootInActiveWindow ?: return emptyList()
        val collected = mutableListOf<AccessibleUiNode>()
        var badgeCounter = 1

        fun traverse(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val text = node.text?.toString().orEmpty().trim()
            val desc = node.contentDescription?.toString().orEmpty().trim()
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val isActionable = node.isClickable || node.isEditable || text.isNotEmpty() || desc.isNotEmpty()
            if (isActionable && rect.width() > 0 && rect.height() > 0 && collected.size < 60) {
                val badge = if (node.isClickable || node.isEditable) badgeCounter++ else 0
                collected.add(
                    AccessibleUiNode(
                        badgeNumber = badge,
                        text = text,
                        contentDescription = desc,
                        className = node.className?.toString().orEmpty(),
                        clickable = node.isClickable,
                        editable = node.isEditable,
                        bounds = rect
                    )
                )
            }
            for (i in 0 until node.childCount) {
                traverse(node.getChild(i))
            }
        }

        traverse(root)
        _screenNodes.value = collected
        return collected
    }

    fun readAccessibleScreenText(): String {
        val nodes = refreshScreenNodes()
        if (nodes.isEmpty()) return "No accessible screen elements detected."
        return nodes.joinToString("\n") { node ->
            val prefix = if (node.badgeNumber > 0) "[${node.badgeNumber}] " else "• "
            "$prefix${node.displayLabel}"
        }
    }

    fun clickByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = query.trim().lowercase()
        val matching = findNodeMatching(root) { n ->
            val t = n.text?.toString().orEmpty().lowercase()
            val d = n.contentDescription?.toString().orEmpty().lowercase()
            t.contains(target) || d.contains(target)
        } ?: return false
        return clickNodeOrParent(matching)
    }

    fun clickByBadgeNumber(badgeNumber: Int): Boolean {
        val targetNode = _screenNodes.value.firstOrNull { it.badgeNumber == badgeNumber } ?: return false
        return tapCoordinate(targetNode.bounds.centerX().toFloat(), targetNode.bounds.centerY().toFloat())
    }

    fun tapCoordinate(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun scrollDown(): Boolean {
        val root = rootInActiveWindow ?: return false
        val scrollable = findNodeMatching(root) { it.isScrollable }
        if (scrollable != null && scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
            return true
        }
        val dm = resources.displayMetrics
        return swipeGesture(
            dm.widthPixels * 0.5f,
            dm.heightPixels * 0.72f,
            dm.widthPixels * 0.5f,
            dm.heightPixels * 0.28f
        )
    }

    fun scrollUp(): Boolean {
        val root = rootInActiveWindow ?: return false
        val scrollable = findNodeMatching(root) { it.isScrollable }
        if (scrollable != null && scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
            return true
        }
        val dm = resources.displayMetrics
        return swipeGesture(
            dm.widthPixels * 0.5f,
            dm.heightPixels * 0.28f,
            dm.widthPixels * 0.5f,
            dm.heightPixels * 0.72f
        )
    }

    fun swipeLeft(): Boolean {
        val dm = resources.displayMetrics
        return swipeGesture(
            dm.widthPixels * 0.85f,
            dm.heightPixels * 0.5f,
            dm.widthPixels * 0.15f,
            dm.heightPixels * 0.5f
        )
    }

    fun swipeRight(): Boolean {
        val dm = resources.displayMetrics
        return swipeGesture(
            dm.widthPixels * 0.15f,
            dm.heightPixels * 0.5f,
            dm.widthPixels * 0.85f,
            dm.heightPixels * 0.5f
        )
    }

    private fun swipeGesture(startX: Float, startY: Float, endX: Float, endY: Float): Boolean {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 280L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findNodeMatching(root) { it.isFocused && it.isEditable }
            ?: findNodeMatching(root) { it.isEditable }
            ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun clearFocusedText(): Boolean = typeText("")

    fun deleteLastWord(): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findNodeMatching(root) { it.isFocused && it.isEditable }
            ?: findNodeMatching(root) { it.isEditable }
            ?: return false
        val current = target.text?.toString().orEmpty().trimEnd()
        val idx = current.lastIndexOf(' ')
        val updated = if (idx > 0) current.substring(0, idx) else ""
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun copyScreenSummaryToClipboard(): Boolean {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = readAccessibleScreenText()
        cm.setPrimaryClip(ClipData.newPlainText("GHOST Screen Read", text))
        return true
    }

    fun performBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun performHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun performRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun performNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun performQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    fun performScreenshot(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        } else {
            false
        }
    }

    fun startAutomation() {
        _automationRunning.value = true
    }

    fun stopAutomation() {
        _automationRunning.value = false
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return tapCoordinate(rect.centerX().toFloat(), rect.centerY().toFloat())
    }

    private fun findNodeMatching(
        root: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (root == null) return null
        if (predicate(root)) return root
        for (i in 0 until root.childCount) {
            val found = findNodeMatching(root.getChild(i), predicate)
            if (found != null) return found
        }
        return null
    }

    companion object {
        @Volatile
        var instance: GhostAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _screenNodes = MutableStateFlow<List<AccessibleUiNode>>(emptyList())
        val screenNodes: StateFlow<List<AccessibleUiNode>> = _screenNodes.asStateFlow()

        private val _automationRunning = MutableStateFlow(false)
        val automationRunning: StateFlow<Boolean> = _automationRunning.asStateFlow()

        private val _lastScreenEventTimestamp = MutableStateFlow(0L)
        val lastScreenEventTimestamp: StateFlow<Long> = _lastScreenEventTimestamp.asStateFlow()
    }
}
