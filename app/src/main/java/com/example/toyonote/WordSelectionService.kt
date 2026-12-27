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
import android.widget.TextView
import android.widget.Toast

class WordSelectionService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val windowManager by lazy {
        getSystemService(WINDOW_SERVICE) as WindowManager
    }

    private var overlayView: View? = null
    private var currentWord: String = ""
    private var lastSelectionPackage: String = ""

    private val hideRunnable = Runnable { hideButton() }

    private val longClickCheckRunnable = Runnable {
        val selected = findSelectedTextFromRoot()
        if (selected != null) {
            showButton(selected)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Toast.makeText(this, "To Yonote: служба подключена", Toast.LENGTH_SHORT).show()
        registerShortcutButton()
    }

    private fun registerShortcutButton() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val callback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
                override fun onClicked(controller: AccessibilityButtonController) {
                    val word = findSelectedTextFromRoot()
                        ?: currentWord.takeIf { it.isNotBlank() }
                    if (word != null) {
                        openSaveDialog(word)
                        handler.postDelayed({ hideButton() }, 200L)
                    } else {
                        Toast.makeText(
                            this@WordSelectionService,
                            "Выделенный текст не найден (Stepik не отдаёт это выделение)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            accessibilityButtonController.registerAccessibilityButtonCallback(callback, handler)
        } catch (_: Exception) {
            // Системная кнопка может быть недоступна на части прошивок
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

            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> {
                if (pkg == packageName) return
                handler.removeCallbacks(longClickCheckRunnable)
                handler.postDelayed(longClickCheckRunnable, 400L)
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
            ?: findSelectedTextFromRoot()

        if (selected != null) {
            if (selected.length in 1..MAX_WORD_LENGTH) {
                lastSelectionPackage = pkg
                showButton(selected)
            } else {
                hideButton()
            }
        } else if (nodeHasClearedSelection || event.fromIndex == event.toIndex) {
            hideButton()
        }
    }

    private fun findSelectedTextFromRoot(): String? {
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return null

        return try {
            val rootPkg = root.packageName?.toString().orEmpty()
            if (rootPkg == packageName) return null
            val found = findSelectedText(root, 0)
            if (found != null) {
                lastSelectionPackage = rootPkg
            }
            found
        } finally {
            recycleSafe(root)
        }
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
                val wordToOpen = currentWord
                openSaveDialog(wordToOpen)
                handler.postDelayed({ hideButton() }, 200L)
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
                "Ошибка оверлея: ${e.javaClass.simpleName}: ${e.message}",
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
            // Окно уже могло быть удалено системой
        }
    }

    private fun openSaveDialog(word: String) {
        val intent = Intent(this, SaveWordActivity::class.java).apply {
            action = Intent.ACTION_PROCESS_TEXT
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, word)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Не удалось открыть окно: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun recycleSafe(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    override fun onInterrupt() {
        handler.removeCallbacks(longClickCheckRunnable)
        hideButton()
    }

    override fun onDestroy() {
        handler.removeCallbacks(longClickCheckRunnable)
        hideButton()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_READ_CLIPBOARD = "read_clipboard"
        private const val AUTO_HIDE_MS = 8000L
        private const val MAX_WORD_LENGTH = 120
        // остальной код companion object...
    }
}
