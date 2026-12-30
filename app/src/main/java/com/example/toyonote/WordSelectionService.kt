package com.example.translatetonotes

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class WordSelectionService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val windowManager by lazy {
        getSystemService(WINDOW_SERVICE) as WindowManager
    }

    private var overlayView: View? = null
    private var shortcutCallback: Any? = null
    private var currentWord: String = ""
    private var lastSelectionPackage: String = ""

    private val hideRunnable = Runnable { hideButton() }

    private val toolbarCheckRunnable = Runnable {
        val selected = findSelectedTextFromWindows()
        if (selected != null) {
            showButton(selected)
            return@Runnable
        }
        val toolbarPkg = findSelectionToolbarPackage()
        if (toolbarPkg != null) {
            lastSelectionPackage = toolbarPkg
            showButton("")
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Toast.makeText(this, "To Yonote: service connected", Toast.LENGTH_SHORT).show()
        registerShortcutButton()
    }

    private fun registerShortcutButton() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val callback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
                override fun onClicked(controller: AccessibilityButtonController) {
                    val word = findSelectedTextFromWindows()
                        ?: currentWord.takeIf { it.isNotBlank() }
                    triggerSave(word)
                }
            }
            shortcutCallback = callback
            accessibilityButtonController.registerAccessibilityButtonCallback(callback, handler)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Shortcut button error: ${e.javaClass.simpleName}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString().orEmpty()

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg.isNotEmpty() && pkg != packageName && pkg != "android" && pkg != lastSelectionPackage) {
                    hideButton()
                }
                return
            }

            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                if (pkg == packageName) return
                handler.removeCallbacks(toolbarCheckRunnable)
                handler.postDelayed(toolbarCheckRunnable, 350L)
                return
            }

            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                if (pkg == packageName) return
                if (event.isPassword) {
                    hideButton()
                    return
                }
            }

            else -> return
        }

        val node = event.source
        var nodeIsEditable = false
        var nodeSelection: String? = null
        var nodeHasClearedSelection = false

        if (node != null) {
            try {
                nodeIsEditable = node.isEditable
                if (!nodeIsEditable) {
                    val start = node.textSelectionStart
                    val end = node.textSelectionEnd
                    val nodeText = node.text
                    if (nodeText != null && start >= 0 && end >= 0) {
                        if (start == end) {
                            nodeHasClearedSelection = true
                        } else {
                            val lo = minOf(start, end)
                            val hi = maxOf(start, end)
                            if (hi <= nodeText.length) {
                                nodeSelection = nodeText.subSequence(lo, hi).toString().trim()
                            }
                        }
                    }
                }
            } finally {
                recycleSafe(node)
            }
        }

        if (nodeIsEditable) {
            hideButton()
            return
        }

        val selected = nodeSelection?.takeIf { it.isNotEmpty() }
            ?: extractFromEvent(event)
            ?: findSelectedTextFromWindows()

        if (selected != null) {
            if (selected.length in 1..MAX_WORD_LENGTH) {
                lastSelectionPackage = pkg
                showButton(selected)
            } else {
                hideButton()
            }
        } else {
            val toolbarPkg = findSelectionToolbarPackage()
            if (toolbarPkg != null) {
                lastSelectionPackage = toolbarPkg
                showButton("")
            } else if (nodeHasClearedSelection || event.fromIndex == event.toIndex) {
                hideButton()
            }
        }
    }

    private fun triggerSave(directWord: String?) {
        if (!directWord.isNullOrBlank()) {
            openSaveDialog(directWord, readClipboard = false)
            handler.postDelayed({ hideButton() }, 200L)
            return
        }

        val clickedCopy = clickCopyButtonInWindows()
        if (clickedCopy) {
            Toast.makeText(this, "Copying and opening...", Toast.LENGTH_SHORT).show()
            handler.postDelayed({
                openSaveDialog("", readClipboard = true)
                handler.postDelayed({ hideButton() }, 200L)
            }, 250L)
        } else {
            Toast.makeText(
                this,
                "\"Copy\" not found — reading clipboard",
                Toast.LENGTH_SHORT
            ).show()
            openSaveDialog("", readClipboard = true)
            handler.postDelayed({ hideButton() }, 200L)
        }
    }

    private fun getSortedWindows(): List<AccessibilityWindowInfo> =
        try {
            windows?.sortedByDescending { it.layer }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

    private fun findSelectedTextFromWindows(): String? {
        val winList = getSortedWindows()
        var found: String? = null
        try {
            for (win in winList) {
                if (found != null) break
                val root = try {
                    win.root
                } catch (_: Exception) {
                    null
                } ?: continue
                try {
                    val rootPkg = root.packageName?.toString().orEmpty()
                    if (rootPkg != packageName) {
                        val candidate = findSelectedText(root, 0)
                        if (candidate != null) {
                            lastSelectionPackage = rootPkg
                            found = candidate
                        }
                    }
                } finally {
                    recycleSafe(root)
                }
            }
        } finally {
            winList.forEach { recycleWindowSafe(it) }
        }

        if (found != null) return found

        val activeRoot = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return null

        return try {
            val rootPkg = activeRoot.packageName?.toString().orEmpty()
            if (rootPkg == packageName) return null
            findSelectedText(activeRoot, 0)?.also { lastSelectionPackage = rootPkg }
        } finally {
            recycleSafe(activeRoot)
        }
    }

    private fun findSelectionToolbarPackage(): String? {
        val winList = getSortedWindows()
        var detectedPkg: String? = null
        try {
            for (win in winList) {
                if (detectedPkg != null) break
                val root = try {
                    win.root
                } catch (_: Exception) {
                    null
                } ?: continue
                try {
                    val rootPkg = root.packageName?.toString().orEmpty()
                    if (rootPkg == packageName) continue
                    val copyNode = findCopyNode(root, 0) ?: continue
                    try {
                        if (isSelectionToolbarCopy(copyNode)) {
                            detectedPkg = rootPkg
                        }
                    } finally {
                        if (copyNode !== root) recycleSafe(copyNode)
                    }
                } finally {
                    recycleSafe(root)
                }
            }
        } finally {
            winList.forEach { recycleWindowSafe(it) }
        }
        return detectedPkg
    }

    private fun clickCopyButtonInWindows(): Boolean {
        val winList = getSortedWindows()
        try {
            for (win in winList) {
                val root = try {
                    win.root
                } catch (_: Exception) {
                    null
                } ?: continue
                try {
                    val rootPkg = root.packageName?.toString().orEmpty()
                    if (rootPkg == packageName) continue
                    // Only click a Copy control that belongs to a text-selection
                    // toolbar. A standalone Copy control elsewhere on the page is
                    // never clicked, otherwise unrelated text ends up on the
                    // clipboard and is shown in SaveWordActivity.
                    val copyNode = findCopyNode(root, 0) ?: continue
                    try {
                        if (isSelectionToolbarCopy(copyNode) && clickNodeOrParent(copyNode)) {
                            return true
                        }
                    } finally {
                        if (copyNode !== root) recycleSafe(copyNode)
                    }
                } finally {
                    recycleSafe(root)
                }
            }
        } finally {
            winList.forEach { recycleWindowSafe(it) }
        }
        return false
    }

    private fun findSelectedText(node: AccessibilityNodeInfo?, depth: Int): String? {
        if (node == null || depth > 25) return null

        if (!node.isEditable && !node.isPassword) {
            val start = node.textSelectionStart
            val end = node.textSelectionEnd
            val text = node.text
            if (text != null && start >= 0 && end >= 0 && start != end) {
                val lo = minOf(start, end)
                val hi = maxOf(start, end)
                if (hi <= text.length) {
                    val selected = text.subSequence(lo, hi).toString().trim()
                    if (selected.length in 1..MAX_WORD_LENGTH) return selected
                }
            }
        }

        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            try {
                val found = findSelectedText(child, depth + 1)
                if (found != null) return found
            } finally {
                recycleSafe(child)
            }
        }
        return null
    }

    private fun findCopyNode(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 25) return null

        val label = nodeLabel(node)
        if (label == "копировать" || label == "copy") {
            if (node.isVisibleToUser && !node.isEditable && isClickableNode(node)) {
                return node
            }
        }

        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            val found = findCopyNode(child, depth + 1)
            if (found != null) {
                if (found !== child) recycleSafe(child)
                return found
            }
            recycleSafe(child)
        }
        return null
    }

    private fun hasCompanionAction(node: AccessibilityNodeInfo?, depth: Int): Boolean {
        if (node == null || depth > 25) return false

        val label = nodeLabel(node)
        if (label in COMPANION_LABELS && node.isVisibleToUser && !node.isEditable && isClickableNode(node)) {
            return true
        }

        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            try {
                if (hasCompanionAction(child, depth + 1)) return true
            } finally {
                recycleSafe(child)
            }
        }
        return false
    }

    /**
     * A "Copy" control belongs to a text-selection toolbar only when a nearby
     * ancestor container also holds a companion action (Share, Select all,
     * Translate, Cut, ...). The companion must live inside the same toolbar, so a
     * standalone page Copy control paired with an unrelated Share control
     * elsewhere in the window is rejected. The search climbs a small, bounded
     * number of ancestor levels so nested toolbar layouts are still supported.
     */
    private fun isSelectionToolbarCopy(copyNode: AccessibilityNodeInfo): Boolean {
        var container: AccessibilityNodeInfo? = copyNode.parent
        var hops = 0
        while (container != null && hops < TOOLBAR_MAX_ANCESTOR_HOPS) {
            val hasCompanion = hasCompanionAction(container, 0)
            val parent = if (hasCompanion) null else container.parent
            recycleSafe(container)
            if (hasCompanion) return true
            container = parent
            hops++
        }
        if (container != null) recycleSafe(container)
        return false
    }

    private fun nodeLabel(node: AccessibilityNodeInfo): String =
        (node.text ?: node.contentDescription)?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()

    private fun isClickableNode(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable) return true
        val parent = node.parent ?: return false
        return try {
            parent.isClickable
        } finally {
            recycleSafe(parent)
        }
    }

    private fun clickNodeOrParent(start: AccessibilityNodeInfo): Boolean {
        if (start.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        var current: AccessibilityNodeInfo? = start.parent
        var hops = 0
        while (current != null && hops < 3) {
            val clicked = current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val next = if (clicked) null else current.parent
            recycleSafe(current)
            if (clicked) return true
            current = next
            hops++
        }
        if (current != null) recycleSafe(current)
        return false
    }

    private fun extractFromEvent(event: AccessibilityEvent): String? {
        val from = event.fromIndex
        val to = event.toIndex
        if (from < 0 || to < 0 || from == to) return null

        val full = event.text.joinToString("")
        if (full.isEmpty()) return null

        val lo = minOf(from, to)
        val hi = maxOf(from, to)
        if (hi > full.length) return null

        return full.subSequence(lo, hi).toString().trim().takeIf { it.isNotEmpty() }
    }

    private fun showButton(word: String) {
        currentWord = word
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, AUTO_HIDE_MS)

        if (overlayView != null) return

        val button = TextView(this).apply {
            text = "+ Yonote"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(10), dp(16), dp(10))
            elevation = dp(6).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#1A73E8"))
            }
            setOnClickListener {
                val wordToOpen = currentWord.takeIf { it.isNotBlank() }
                triggerSave(wordToOpen)
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(16)
            y = dp(88)
        }

        try {
            windowManager.addView(button, params)
            overlayView = button
        } catch (e: Exception) {
            overlayView = null
            Toast.makeText(
                this,
                "Overlay error: ${e.javaClass.simpleName}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun hideButton() {
        handler.removeCallbacks(hideRunnable)
        currentWord = ""
        val view = overlayView ?: return
        overlayView = null
        try {
            windowManager.removeView(view)
        } catch (_: Exception) {
            // The window may have already been removed by the system
        }
    }

    private fun openSaveDialog(word: String, readClipboard: Boolean) {
        val intent = Intent(this, SaveWordActivity::class.java).apply {
            action = Intent.ACTION_PROCESS_TEXT
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, word)
            putExtra(EXTRA_READ_CLIPBOARD, readClipboard)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Failed to open window: ${e.javaClass.simpleName}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun recycleSafe(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun recycleWindowSafe(window: AccessibilityWindowInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            window.recycle()
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    override fun onInterrupt() {
        handler.removeCallbacks(toolbarCheckRunnable)
        hideButton()
    }

    override fun onDestroy() {
        handler.removeCallbacks(toolbarCheckRunnable)
        hideButton()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_READ_CLIPBOARD = "read_clipboard"
        private const val AUTO_HIDE_MS = 8000L
        private const val MAX_WORD_LENGTH = 120
        private const val TOOLBAR_MAX_ANCESTOR_HOPS = 4
        private val COMPANION_LABELS = setOf(
            "поделиться",
            "share",
            "выбрать всё",
            "выбрать все",
            "select all",
            "перевести",
            "translate",
            "вырезать",
            "cut"
        )
    }
}
