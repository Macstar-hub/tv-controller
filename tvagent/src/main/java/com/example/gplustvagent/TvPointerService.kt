package com.example.gplustvagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

// Keep the component name so installed TVs retain the user's accessibility setting.
internal class TvPointerService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var cursor: TvCursorView? = null
    private val expirePointer = Runnable { hidePointer() }

    override fun onServiceConnected() {
        active = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = hidePointer()

    override fun onUnbind(intent: Intent?): Boolean {
        hidePointer()
        if (active === this) active = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        hidePointer()
        if (active === this) active = null
        super.onDestroy()
    }

    fun pointer(action: PointerAction, x: Int, y: Int): Boolean {
        when (action) {
            PointerAction.START -> {
                hidePointer()
                val view = TvCursorView(this)
                try {
                    getSystemService(WindowManager::class.java).addView(view, view.overlayLayout())
                } catch (_: WindowManager.BadTokenException) {
                    return false
                } catch (_: WindowManager.InvalidDisplayException) {
                    return false
                } catch (_: SecurityException) {
                    return false
                }
                cursor = view
            }
            PointerAction.MOVE -> (cursor ?: return false).move(x, y)
            PointerAction.CLICK -> {
                val view = cursor ?: return false
                view.move(x, y)
                val point = view.positionOnScreen() ?: return false
                if (!clickAt(point)) return false
            }
            PointerAction.STOP -> {
                hidePointer()
                return true
            }
        }
        main.removeCallbacks(expirePointer)
        main.postDelayed(expirePointer, 3_000)
        return true
    }

    fun hidePointer() {
        main.removeCallbacks(expirePointer)
        val view = cursor ?: return
        cursor = null
        try {
            getSystemService(WindowManager::class.java).removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // The window manager may already have removed the overlay when the service stopped.
        }
    }

    private fun clickAt(point: PointF): Boolean {
        val clicked = useNode(rootInActiveWindow) { root ->
            clickNodeAt(root, point.x.toInt(), point.y.toInt(), Rect(), remainingDepth = 32)
        }
        if (clicked || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return clicked

        val path = Path().apply { moveTo(point.x, point.y) }
        val tap = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return dispatchGesture(tap, null, null)
    }

    private fun clickNodeAt(node: AccessibilityNodeInfo, x: Int, y: Int, bounds: Rect, remainingDepth: Int): Boolean {
        if (!node.isVisibleToUser || !node.isEnabled) return false
        node.getBoundsInScreen(bounds)
        if (!bounds.contains(x, y)) return false

        if (remainingDepth > 0) {
            for (index in node.childCount - 1 downTo 0) {
                val clicked = useNode(node.getChild(index)) { child ->
                    clickNodeAt(child, x, y, bounds, remainingDepth - 1)
                }
                if (clicked) return true
            }
        }
        return node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun navigate(action: NavigationAction): Boolean = when (action) {
        NavigationAction.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
        NavigationAction.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
        NavigationAction.UP -> applyToFocus(View.FOCUS_UP)
        NavigationAction.DOWN -> applyToFocus(View.FOCUS_DOWN)
        NavigationAction.LEFT -> applyToFocus(View.FOCUS_LEFT)
        NavigationAction.RIGHT -> applyToFocus(View.FOCUS_RIGHT)
        NavigationAction.OK -> applyToFocus(null)
    }

    private fun applyToFocus(direction: Int?): Boolean {
        return useNode(rootInActiveWindow) { root ->
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            if (focused == null) {
                if (direction == null) false
                else useNode(root.focusSearch(View.FOCUS_FORWARD), ::focus)
            } else {
                useNode(focused) { node ->
                    if (direction == null) clickFocused(node)
                    else useNode(node.focusSearch(direction), ::focus)
                }
            }
        }
    }

    private fun focus(node: AccessibilityNodeInfo): Boolean =
        node.isVisibleToUser && node.isEnabled && node.isFocusable &&
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)

    private fun clickFocused(node: AccessibilityNodeInfo, remainingAncestors: Int = 6): Boolean {
        if (!node.isVisibleToUser || !node.isEnabled) return false
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        if (remainingAncestors == 0) return false
        return useNode(node.parent) { clickFocused(it, remainingAncestors - 1) }
    }

    @Suppress("DEPRECATION")
    private inline fun useNode(node: AccessibilityNodeInfo?, block: (AccessibilityNodeInfo) -> Boolean): Boolean {
        if (node == null) return false
        return try {
            block(node)
        } finally {
            node.recycle()
        }
    }

    companion object {
        var active: TvPointerService? = null
            private set
    }
}
