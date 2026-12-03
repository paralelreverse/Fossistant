package org.fossistant.assistant.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * On-Device Agentic Accessibility Service enabling Gemma 4 E2B QAT to read the active screen,
 * click UI buttons, scroll lists, and perform multi-step device control tasks locally.
 */
class FossistantAgentAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        // Bound by the system: a moment when starting the microphone foreground service is allowed.
        VoiceWakeWordService.startIfEnabled(applicationContext)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Event-driven updates are only inspected on-demand when an agent tool call executes,
        // avoiding background CPU wakeups and preserving battery life.
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        hideFloatingAgentBlob()
        if (activeInstance === this) {
            activeInstance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        hideFloatingAgentBlob()
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    /**
     * Collects a compact text & interactive element summary of the active window,
     * including buttons, input fields, scrollable containers, and package name.
     */
    fun dumpCurrentScreenSummary(maxNodes: Int = 80): String {
        val root = rootInActiveWindow ?: return "No active screen window available."
        val sb = StringBuilder()
        sb.appendLine("Active App: ${root.packageName ?: "unknown"}")
        var collected = 0
        var visited = 0
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(root to 0)

        while (queue.isNotEmpty() && collected < maxNodes && visited < MAX_TRAVERSAL_NODES) {
            val (node, depth) = queue.removeFirst()
            visited++
            val text = node.text?.toString()?.trim()
            val desc = node.contentDescription?.toString()?.trim()
            val hint = node.hintText?.toString()?.trim()
            val isClickable = node.isClickable
            val isEditable = node.isEditable
            val isScrollable = node.isScrollable

            val label = text ?: desc ?: hint
            if (!label.isNullOrEmpty() || isEditable || isClickable) {
                collected++
                val tag = when {
                    isEditable -> "[InputField/Editable]"
                    isClickable -> "[Button/Clickable]"
                    isScrollable -> "[ScrollableList]"
                    else -> "[Text]"
                }
                sb.appendLine("$tag ${label ?: "(unlabeled)"}")
            }
            if (depth < MAX_TRAVERSAL_DEPTH && collected < maxNodes) {
                for (i in 0 until node.childCount) {
                    if (visited + queue.size >= MAX_TRAVERSAL_NODES) break
                    node.getChild(i)?.let { queue.addLast(it to (depth + 1)) }
                }
            }
        }
        return sb.toString().trim()
    }

    /**
     * Finds a node matching [queryText] (case-insensitive) in a single bounded BFS pass
     * (preferring exact matches over substring matches) and clicks it or its nearest clickable parent.
     */
    fun clickNodeByText(queryText: String): Boolean {
        if (queryText.isBlank()) return false
        val root = rootInActiveWindow ?: return false
        val cleanQuery = queryText.trim().lowercase()

        fun clickNearestAncestor(start: AccessibilityNodeInfo?): Boolean {
            var current = start
            var hops = 0
            while (current != null && hops++ < MAX_TRAVERSAL_DEPTH) {
                if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                current = current.parent
            }
            return false
        }

        // Single bounded BFS pass: exact matches click immediately; substring candidates are collected for fallback.
        val substringCandidates = ArrayList<AccessibilityNodeInfo>(8)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(root to 0)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_TRAVERSAL_NODES) {
            val (node, depth) = queue.removeFirst()
            visited++
            val text = node.text?.toString()?.trim()?.lowercase()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase()
            val hint = node.hintText?.toString()?.trim()?.lowercase()
            val primaryLabel = text ?: desc ?: hint
            if (primaryLabel == cleanQuery && clickNearestAncestor(node)) {
                return true
            }
            if (substringCandidates.size < 16 && (
                    (text != null && text.contains(cleanQuery)) ||
                    (desc != null && desc.contains(cleanQuery)) ||
                    (hint != null && hint.contains(cleanQuery))
                )
            ) {
                substringCandidates.add(node)
            }
            if (depth < MAX_TRAVERSAL_DEPTH) {
                for (i in 0 until node.childCount) {
                    if (visited + queue.size >= MAX_TRAVERSAL_NODES) break
                    node.getChild(i)?.let { queue.addLast(it to (depth + 1)) }
                }
            }
        }

        // Fallback 1: AccessibilityManager indexed text lookup (covers off-tree virtual nodes)
        val indexedMatches = root.findAccessibilityNodeInfosByText(cleanQuery)
        for (node in indexedMatches) {
            if (clickNearestAncestor(node)) return true
        }
        // Fallback 2: substring matches discovered during the single BFS pass
        for (node in substringCandidates) {
            if (clickNearestAncestor(node)) return true
        }
        return false
    }

    /**
     * Types [text] into an editable input field on the active screen.
     * If [targetField] is provided, attempts to target that field; otherwise uses active focus or the first editable node.
     */
    fun inputTextIntoNode(text: String, targetField: String? = null): Boolean {
        val root = rootInActiveWindow ?: return false
        val arguments = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }

        val cleanTarget = targetField?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (cleanTarget != null) {
            val matches = root.findAccessibilityNodeInfosByText(targetField)
            for (node in matches) {
                if (node.isEditable && node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) {
                    return true
                }
            }
        }

        // Single bounded BFS to find either a label-matched editable field or the first editable fallback.
        var matchedEditable: AccessibilityNodeInfo? = null
        var firstEditable: AccessibilityNodeInfo? = null
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(root to 0)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_TRAVERSAL_NODES) {
            val (node, depth) = queue.removeFirst()
            visited++
            if (node.isEditable) {
                if (firstEditable == null) firstEditable = node
                if (cleanTarget != null && matchedEditable == null) {
                    val label = listOfNotNull(node.text, node.contentDescription, node.hintText)
                        .joinToString(" ").lowercase()
                    if (label.contains(cleanTarget)) {
                        matchedEditable = node
                        break
                    }
                } else if (cleanTarget == null) {
                    break
                }
            }
            if (depth < MAX_TRAVERSAL_DEPTH) {
                for (i in 0 until node.childCount) {
                    if (visited + queue.size >= MAX_TRAVERSAL_NODES) break
                    node.getChild(i)?.let { queue.addLast(it to (depth + 1)) }
                }
            }
        }

        if (matchedEditable?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments) == true) {
            return true
        }

        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable && focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) {
            return true
        }

        return firstEditable?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments) ?: false
    }

    /**
     * Scrolls the first scrollable container on the active screen (bounded BFS).
     */
    fun scrollActiveScreen(forward: Boolean = true): Boolean {
        val root = rootInActiveWindow ?: return false
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(root to 0)
        var visited = 0
        var scrollable: AccessibilityNodeInfo? = null

        while (queue.isNotEmpty() && visited < MAX_TRAVERSAL_NODES) {
            val (node, depth) = queue.removeFirst()
            visited++
            if (node.isScrollable) {
                scrollable = node
                break
            }
            if (depth < MAX_TRAVERSAL_DEPTH) {
                for (i in 0 until node.childCount) {
                    if (visited + queue.size >= MAX_TRAVERSAL_NODES) break
                    node.getChild(i)?.let { queue.addLast(it to (depth + 1)) }
                }
            }
        }
        val target = scrollable ?: return false
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return target.performAction(action)
    }

    /**
     * Captures the current screen as a JPEG (longest side [maxDimension]) for Gemma's vision encoder.
     * Needs Android 11+; returns null when unavailable or refused.
     */
    suspend fun captureScreenshotJpeg(maxDimension: Int = 768): ByteArray? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return null
        return kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val jpeg = runCatching {
                            val bitmap = screenshot.hardwareBuffer.use { hwBuffer ->
                                val hardware = android.graphics.Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                                try {
                                    hardware?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                                } finally {
                                    hardware?.recycle()
                                }
                            }
                            bitmap?.let {
                                try {
                                    val scale = minOf(1f, maxDimension.toFloat() / maxOf(it.width, it.height))
                                    val scaled = if (scale < 1f) {
                                        android.graphics.Bitmap.createScaledBitmap(it, (it.width * scale).toInt(), (it.height * scale).toInt(), true)
                                    } else {
                                        it
                                    }
                                    try {
                                        val out = java.io.ByteArrayOutputStream()
                                        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)
                                        out.toByteArray()
                                    } finally {
                                        if (scaled !== it) scaled.recycle()
                                    }
                                } finally {
                                    it.recycle()
                                }
                            }
                        }.getOrNull()
                        if (continuation.isActive) continuation.resumeWith(Result.success(jpeg))
                    }

                    override fun onFailure(errorCode: Int) {
                        if (continuation.isActive) continuation.resumeWith(Result.success(null))
                    }
                }
            )
        }
    }

    fun performGlobalBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun performGlobalHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    /** Lock screen, screenshot, notifications, quick settings, recents, ... (see [SystemControls]). */
    fun globalAction(action: Int): Boolean = performGlobalAction(action)

    private var floatingBlobView: org.fossistant.assistant.ui.components.FloatingAgentBlobView? = null
    private var windowManager: android.view.WindowManager? = null

    /**
     * Shows a small floating circular Cosmic AI Blob in the top-right corner of the screen
     * to signify that Phone Use / Agent Mode is controlling the phone.
     * Tapping the blob triggers [onStop].
     */
    fun showFloatingAgentBlob(onStop: () -> Unit) {
        val showBlock = Runnable {
            if (floatingBlobView != null) return@Runnable
            val wm = getSystemService(WINDOW_SERVICE) as? android.view.WindowManager ?: return@Runnable
            windowManager = wm

            val density = resources.displayMetrics.density
            val sizePx = (64 * density).toInt()

            val params = android.view.WindowManager.LayoutParams(
                sizePx,
                sizePx,
                android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT
            ).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.END
                x = (16 * density).toInt()
                y = (42 * density).toInt()
            }

            val blobView = org.fossistant.assistant.ui.components.FloatingAgentBlobView(this) {
                hideFloatingAgentBlob()
                onStop()
            }

            try {
                wm.addView(blobView, params)
                floatingBlobView = blobView
            } catch (e: Exception) {
                floatingBlobView = null
                android.util.Log.e("AgentAccessibility", "Failed to add floating agent blob view", e)
            }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            showBlock.run()
        } else {
            android.os.Handler(android.os.Looper.getMainLooper()).post(showBlock)
        }
    }

    /**
     * Hides and destroys the floating agent blob view.
     */
    fun hideFloatingAgentBlob() {
        val hideBlock = Runnable {
            floatingBlobView?.let { view ->
                try {
                    windowManager?.removeView(view)
                } catch (e: Exception) {
                    android.util.Log.e("AgentAccessibility", "Failed to remove floating agent blob view", e)
                }
                floatingBlobView = null
            }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            hideBlock.run()
        } else {
            android.os.Handler(android.os.Looper.getMainLooper()).post(hideBlock)
        }
    }

    /**
     * Updates the dynamic animation state (thinking, talking, listening, idle)
     * and audio levels of the floating blob.
     */
    fun updateBlobState(
        activityState: org.fossistant.assistant.ui.components.BlobActivityState,
        voiceRmsLevel: Float = 0f,
        ttsAudioLevel: Float = 0f
    ) {
        floatingBlobView?.updateState(activityState, voiceRmsLevel, ttsAudioLevel)
    }

    companion object {
        private const val MAX_TRAVERSAL_NODES = 600
        private const val MAX_TRAVERSAL_DEPTH = 32

        private val screenshotExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "Fossistant-Screenshot").apply { isDaemon = true }
        }

        @Volatile
        var activeInstance: FossistantAgentAccessibilityService? = null
            private set

        val isAgentModeActive: Boolean
            get() = activeInstance?.floatingBlobView != null

        fun showFloatingBlobIfServiceActive(onStop: () -> Unit): Boolean {
            val service = activeInstance ?: return false
            service.showFloatingAgentBlob(onStop)
            return true
        }

        fun hideFloatingBlob() {
            activeInstance?.hideFloatingAgentBlob()
        }

        fun updateFloatingBlobState(
            activityState: org.fossistant.assistant.ui.components.BlobActivityState,
            voiceRmsLevel: Float = 0f,
            ttsAudioLevel: Float = 0f
        ) {
            activeInstance?.updateBlobState(activityState, voiceRmsLevel, ttsAudioLevel)
        }
    }
}
