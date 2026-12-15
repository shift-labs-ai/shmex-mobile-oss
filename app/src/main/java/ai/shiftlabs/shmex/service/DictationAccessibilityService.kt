package ai.shiftlabs.shmex.service

import ai.shiftlabs.shmex.audio.Recorder
import ai.shiftlabs.shmex.core.LastRun
import ai.shiftlabs.shmex.core.Settings
import ai.shiftlabs.shmex.core.TAG
import ai.shiftlabs.shmex.overlay.BubbleView
import ai.shiftlabs.shmex.transcription.OpenAiEngine
import ai.shiftlabs.shmex.transcription.TranscriptionException
import ai.shiftlabs.shmex.ui.MainActivity
import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Shows the bubble whenever a text field is ready for typing, and types the dictated
 * words at the cursor.
 *
 * It learns about text fields the way a keyboard does (Android tells it when an editor
 * starts and stops taking input). It reads text only in the field being dictated into: up to
 * 300 characters before the cursor as a spelling hint (when the person allows it, never in
 * private fields), and that field's text right after typing, to check the words arrived.
 */
class DictationAccessibilityService : AccessibilityService(), BubbleView.Listener {

    private enum class Phase { IDLE, LISTENING, WORKING, SHOWING }

    private var inputSession = 0L

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recorder = Recorder()
    private lateinit var settings: Settings
    private lateinit var windowManager: WindowManager
    private lateinit var keyguard: KeyguardManager

    private var bubble: BubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var lastKeyboard: Rect? = null
    private var dragLiftPx = 0f
    private var dragging = false

    private var phase = Phase.IDLE
    private var session: Job? = null
    private var cancelled = false
    private val refresh = Runnable { refreshBubble() }
    private val settle = Runnable { refreshBubble() }

    // ── Lifecycle ───────────────────────────────────────────────────────

    override fun onServiceConnected() {
        super.onServiceConnected()
        settings = Settings.get(this)
        settings.importSetupFile(this)
        windowManager = getSystemService(WindowManager::class.java)
        keyguard = getSystemService(KeyguardManager::class.java)
        Log.i(TAG, "service connected")
        SwitchedOffNotice.clear(this)
        scheduleRefresh()
    }

    /** Android unbinds the service when it is switched off, in Settings or by the shortcut. */
    override fun onUnbind(intent: Intent?): Boolean {
        Log.i(TAG, "service switched off")
        onCancel()
        session?.cancel()
        SwitchedOffNotice.show(this)
        return super.onUnbind(intent)
    }

    override fun onCreateInputMethod(): InputMethod = FieldWatcher()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Window changes are how the keyboard opening, closing or resizing is noticed.
        if (event != null) scheduleRefresh()
    }

    override fun onInterrupt() = onCancel()

    override fun onDestroy() {
        scope.cancel()
        recorder.stop()
        RecordingService.stop(this)
        main.removeCallbacks(refresh)
        main.removeCallbacks(settle)
        removeBubble()
        super.onDestroy()
    }

    /** Android calls this exactly when a keyboard would be told a field wants text. */
    private inner class FieldWatcher : InputMethod(this@DictationAccessibilityService) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            if (!restarting) inputSession++
            scheduleRefresh()
        }

        override fun onFinishInput() {
            inputSession++
            super.onFinishInput()
            scheduleRefresh()
        }
    }

    // ── When the bubble shows ────────────────────────────────────────────

    private fun scheduleRefresh() {
        main.removeCallbacks(refresh)
        main.postDelayed(refresh, 120)
    }

    private fun refreshBubble() {
        val keyboard = keyboardBounds()
        if (keyboard != null && keyboard != lastKeyboard) {
            // The keyboard may still be sliding in or resizing: measure again once it has
            // settled, so the bubble ends up above it rather than on top of it.
            main.removeCallbacks(settle)
            main.postDelayed(settle, 350)
            main.postDelayed(settle, 900)
        }
        if (keyboard != null) lastKeyboard = keyboard
        if (keyguard.isKeyguardLocked) {
            onCancel()
            removeBubble()
            return
        }
        val fieldReady = keyboard != null && currentField()?.let(::allowsDictation) == true && !keyguard.isKeyguardLocked
        when {
            fieldReady || phase != Phase.IDLE -> {
                showBubble(keyboard ?: lastKeyboard)
            }
            else -> removeBubble()
        }
    }

    private fun currentField(): EditorInfo? {
        val method = inputMethod ?: return null
        return if (method.currentInputStarted) method.currentInputEditorInfo else null
    }

    private fun activeTarget(): InputTarget? {
        if (keyguard.isKeyguardLocked) return null
        val field = currentField()?.takeIf(::allowsDictation) ?: return null
        return InputTarget(field.packageName ?: return null, field.fieldId, field.inputType, inputSession)
    }

    private fun allowsDictation(field: EditorInfo): Boolean {
        val type = field.inputType
        if (type == InputType.TYPE_NULL) return false
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT ->
                variation != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
                    variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
                    variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            else -> false // numbers, phone numbers and dates aren't worth dictating
        } && field.packageName !in BLOCKED_PACKAGES
    }

    /** Where the on-screen keyboard is (all of its windows together), or null when it is closed. */
    private fun keyboardBounds(): Rect? {
        val all = try { windows } catch (e: Exception) { return null }
        val bounds = Rect()
        var keyboard: Rect? = null
        for (window in all) {
            if (window.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            window.getBoundsInScreen(bounds)
            if (bounds.height() > dp(120f)) keyboard = keyboard?.apply { union(bounds) } ?: Rect(bounds)
        }
        return keyboard
    }

    // ── The bubble window ────────────────────────────────────────────────

    private fun showBubble(keyboard: Rect?) {
        val screen = windowManager.currentWindowMetrics.bounds
        val view = bubble ?: BubbleView(this, this).also { bubble = it }
        val size = dp(68f) // bubble plus its shadow room
        val lift = dp(settings.bubbleLiftDp.toFloat()) + dragLiftPx
        val floor = keyboard?.top?.toFloat() ?: (screen.bottom - dp(120f))
        // Never lower than just above the keyboard, whatever height was saved by dragging.
        val lowest = if (keyboard != null) keyboard.top - size - dp(8f) else screen.bottom - size
        val y = (floor - size - lift).coerceIn(dp(48f), maxOf(dp(48f), lowest))
        // Dragging stores a physical edge, not the reading direction.
        val rtl = resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        val gravity = Gravity.TOP or if (settings.bubbleOnRight != rtl) Gravity.END else Gravity.START

        val current = bubbleParams
        if (current == null) {
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            )
            params.gravity = gravity
            params.x = 0
            params.y = y.roundToInt()
            params.title = "Shmex Mobile bubble"
            try {
                windowManager.addView(view, params)
                bubbleParams = params
            } catch (e: Exception) {
                Log.w(TAG, "bubble not shown: ${e.javaClass.simpleName}")
                bubble = null
            }
        } else if (!dragging && (current.y != y.roundToInt() || current.gravity != gravity || current.x != 0)) {
            current.y = y.roundToInt()
            current.gravity = gravity
            current.x = 0
            runCatching { windowManager.updateViewLayout(view, current) }
        }
    }

    private fun removeBubble() {
        bubble?.let { runCatching { windowManager.removeView(it) } }
        bubble = null
        bubbleParams = null
        dragLiftPx = 0f
        dragging = false
    }

    override fun onDragged(dx: Float, dy: Float) {
        val params = bubbleParams ?: return
        val view = bubble ?: return
        val screen = windowManager.currentWindowMetrics.bounds
        dragging = true
        params.y = (params.y + dy).roundToInt().coerceIn(dp(48f).roundToInt(), screen.bottom - view.height)
        params.x = (params.x + if (settings.bubbleOnRight) -dx else dx).roundToInt().coerceAtLeast(0)
        dragLiftPx -= dy
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    override fun onDragEnded() {
        val params = bubbleParams ?: return
        val view = bubble ?: return
        val screen = windowManager.currentWindowMetrics.bounds
        // Snap to whichever edge is nearer and remember the height above the keyboard.
        if (params.x + view.width / 2 > screen.width() / 2) settings.bubbleOnRight = !settings.bubbleOnRight
        val lifted = (dp(settings.bubbleLiftDp.toFloat()) + dragLiftPx) / resources.displayMetrics.density
        settings.bubbleLiftDp = lifted.roundToInt().coerceIn(0, 600)
        dragLiftPx = 0f
        dragging = false
        refreshBubble()
    }

    // ── A dictation, start to finish ─────────────────────────────────────

    override fun onStart() {
        if (phase != Phase.IDLE) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return show("Allow the microphone first. Tap to open", isError = true, record = false)
        }
        val target = activeTarget() ?: return refreshBubble()
        if (!settings.openAiConfigured) return show("Tap to add an OpenAI key", true, false)
        val field = currentField() ?: return
        val privateField = field.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        val hint = if (allowHint(settings.useContext, privateField)) textBeforeCursor() else null

        phase = Phase.LISTENING
        cancelled = false
        bubble?.state = BubbleView.State.Listening
        recorder.prepare()
        RecordingService.start(this)
        val startedAt = System.currentTimeMillis()
        Log.i(TAG, "listening (context ${hint?.length ?: 0} chars)")

        session = scope.launch {
            val recording = try {
                recorder.record(MAX_RECORDING_MILLIS) { level ->
                    main.post { bubble?.pushLevel(level) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "recording failed: ${e.javaClass.simpleName}")
                return@launch fail("Couldn't use the microphone", startedAt)
            } finally {
                RecordingService.stop(this@DictationAccessibilityService)
            }
            Log.i(TAG, "recorded ${recording.millis} ms, peak ${recording.peak}")
            if (cancelled) return@launch finish()
            if (recording.millis < 350) return@launch fail("Too short. Tap, speak, tap again", startedAt)
            if (recording.peak < SILENCE_PEAK) return@launch fail("Didn't hear anything", startedAt)

            phase = Phase.WORKING
            bubble?.state = BubbleView.State.Working
            val stoppedAt = System.currentTimeMillis()
            val transcript = try {
                OpenAiEngine.transcribe(settings, recording.toWav(), hint.takeIf { settings.useContext })
            } catch (e: TranscriptionException) {
                Log.w(TAG, "transcription failed: ${e.userMessage}")
                return@launch fail(e.userMessage, startedAt)
            } catch (e: Exception) {
                Log.w(TAG, "transcription failed: ${e.javaClass.simpleName}")
                return@launch fail("Something went wrong. Try again", startedAt)
            }
            val took = System.currentTimeMillis() - stoppedAt
            Log.i(TAG, "transcribed by ${transcript.engine}, $took ms after you stopped, ${transcript.text.length} chars")
            if (transcript.text.isEmpty()) return@launch fail("Didn't catch any words", startedAt)

            val typing = Typing()
            if (keyguard.isKeyguardLocked) return@launch finish()
            val typedOk = type(transcript.text, target, typing)
            if (keyguard.isKeyguardLocked) return@launch finish()
            Log.i(TAG, "typing ${typing.outcome.label} (readback ${typing.readback}, field ${typing.fieldCheck})")
            if (typedOk) {
                settings.lastRun = LastRun(System.currentTimeMillis(), transcript.engine, took, null)
                phase = Phase.SHOWING
                bubble?.state = BubbleView.State.Done
                delay(700)
            } else {
                copyToClipboard(transcript.text)
                settings.lastRun = LastRun(System.currentTimeMillis(), transcript.engine, took, "Couldn't type it; copied instead")
                phase = Phase.SHOWING
                bubble?.state = BubbleView.State.Message("Copied. Long-press the box and paste", isError = false)
                delay(4500)
            }
            finish()
        }
    }

    override fun onFinish() {
        if (phase == Phase.LISTENING) recorder.stop()
    }

    override fun onCancel() {
        if (phase != Phase.LISTENING) return
        cancelled = true
        recorder.stop()
    }

    override fun onMessageTapped() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        session?.cancel()
        finish()
    }

    private suspend fun fail(message: String, startedAt: Long) {
        settings.lastRun = LastRun(System.currentTimeMillis(), null, System.currentTimeMillis() - startedAt, message)
        phase = Phase.SHOWING
        bubble?.state = BubbleView.State.Message(message, isError = true)
        delay(3500)
        finish()
    }

    /** A notice that isn't the end of a dictation, such as a missing permission. */
    private fun show(message: String, isError: Boolean, record: Boolean) {
        if (record) settings.lastRun = LastRun(System.currentTimeMillis(), null, 0, message)
        phase = Phase.SHOWING
        bubble?.state = BubbleView.State.Message(message, isError)
        session = scope.launch {
            delay(3500)
            finish()
        }
    }

    private fun finish() {
        phase = Phase.IDLE
        bubble?.state = BubbleView.State.Idle
        scheduleRefresh()
    }

    // ── Reading and typing in the field ──────────────────────────────────

    private fun textBeforeCursor(): String? =
        inputMethod?.currentInputConnection
            ?.let { textBefore(it, CONTEXT_CHARS) }
            ?.toString()?.takeIf { it.isNotBlank() }

    /** How a dictation reached the field, for the log. */
    private enum class Outcome(val label: String) {
        TYPED("typed"),
        TYPED_UNCONFIRMED("typed-unconfirmed"),
        PASTED("pasted"),
        COPIED("copied"),
    }

    /** What happened while typing one dictation: flags only, never words. */
    private class Typing {
        var readback: Boolean? = null
        var fieldCheck: Boolean? = null
        var outcome = Outcome.COPIED
    }

    /**
     * Types at the cursor, in the field the dictation started in. False when that isn't possible.
     *
     * Sending text through the keyboard connection is one-way: Android never says whether the
     * app took it, and WhatsApp sometimes drops it (the bubble said "done" and the box stayed
     * empty). So the text is looked for afterwards, first through the keyboard connection and,
     * when that can't read the field, through the screen-reader view of the focused field. When
     * it is missing, it is pasted into the focused field.
     */
    private suspend fun type(text: String, target: InputTarget, typing: Typing): Boolean {
        if (!target.accepts(activeTarget())) return false
        val connection = inputMethod?.currentInputConnection
        var fieldBefore: String? = null
        if (connection != null) {
            val before = textBefore(connection, 1)?.lastOrNull()
            val needsSpace = before != null && !before.isWhitespace() && before !in "([{\"'“‘/-"
            val typed = if (needsSpace) " $text" else text
            fieldBefore = focusedField(target)?.written()
            connection.commitText(typed, 1, null)

            typing.readback = landed(connection, typed, target)
            if (typing.readback == null) typing.fieldCheck = landedInField(target, typed, fieldBefore)
            when {
                typing.readback == true || typing.fieldCheck == true -> {
                    typing.outcome = Outcome.TYPED
                    return true
                }
                typing.readback == null && typing.fieldCheck == null -> {
                    // Neither view of the field can be read: trust the connection, as before.
                    typing.outcome = Outcome.TYPED_UNCONFIRMED
                    return true
                }
            }
            Log.w(TAG, "typed text did not arrive; pasting instead")
        }
        val pasted = pasteIntoFocusedField(text, target, fieldBefore)
        typing.outcome = if (pasted) Outcome.PASTED else Outcome.COPIED
        return pasted
    }

    private fun textBefore(connection: InputMethod.AccessibilityInputConnection, chars: Int): CharSequence? = try {
        val around = connection.getSurroundingText(chars, 0, 0)
        // No cursor position means the app didn't really answer: treat it as unreadable.
        if (around == null || around.selectionStart < 0) null
        else around.text.subSequence(0, around.selectionStart.coerceAtMost(around.text.length))
    } catch (e: Exception) {
        null
    }

    /** True once the typed text sits before the cursor, false if it never shows up, null if unreadable. */
    private suspend fun landed(connection: InputMethod.AccessibilityInputConnection, typed: String, target: InputTarget): Boolean? {
        val tail = signature(typed.takeLast(TYPED_CHECK_CHARS))
        if (tail.isEmpty()) return null
        var readable = false
        repeat(TYPED_CHECK_TRIES) {
            delay(TYPED_CHECK_STEP_MILLIS)
            if (!target.accepts(activeTarget())) return null
            val now = textBefore(connection, typed.length + 64)
            if (now != null) {
                readable = true
                if (signature(now.toString()).endsWith(tail)) return true
            }
        }
        return if (readable) false else null
    }

    /** The focused editable field, if it belongs to the app the dictation started in. */
    private fun focusedField(target: InputTarget): AccessibilityNodeInfo? {
        if (!target.accepts(activeTarget())) return null
        val focused = try { rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (e: Exception) { null }
        return focused?.takeIf { it.isEditable && !it.isPassword && it.packageName?.toString() == target.app }
    }

    /**
     * The same check through the screen-reader view of the field: true once the field holds
     * more of the typed words than before, false if it never does, null if there is no field.
     */
    private suspend fun landedInField(target: InputTarget, typed: String, before: String?): Boolean? {
        val tail = signature(typed.takeLast(TYPED_CHECK_CHARS))
        if (tail.isEmpty()) return null
        val had = countOf(signature(before.orEmpty()), tail)
        var seen = false
        repeat(TYPED_CHECK_TRIES) {
            delay(TYPED_CHECK_STEP_MILLIS)
            val node = focusedField(target) ?: return@repeat
            node.refresh()
            val now = node.written() ?: return@repeat
            seen = true
            if (countOf(signature(now), tail) > had) return true
        }
        return if (seen) false else null
    }

    private fun countOf(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var at = haystack.indexOf(needle)
        while (at >= 0) { count++; at = haystack.indexOf(needle, at + 1) }
        return count
    }

    /** Letters and digits only, so an app's own spacing or emoji swaps don't fool the check. */
    private fun signature(text: String) = text.filter { it.isLetterOrDigit() }

    /**
     * Pastes into the field that has focus, if it is in the app the dictation started in.
     * [beforeTyping] is the field's text before the words were typed, when known.
     */
    private suspend fun pasteIntoFocusedField(text: String, target: InputTarget, beforeTyping: String?): Boolean {
        val focused = focusedField(target) ?: return false
        val tail = signature(text.takeLast(TYPED_CHECK_CHARS))
        val before = countOf(signature(focused.written().orEmpty()), tail)
        // The typed words may have turned up late after all: don't paste them a second time.
        if (beforeTyping != null && tail.isNotEmpty() && before > countOf(signature(beforeTyping), tail)) return true
        copyToClipboard(text)
        if (!focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return false
        delay(TYPED_CHECK_STEP_MILLIS)
        if (!target.accepts(activeTarget())) return false
        focused.refresh()
        val pasted = tail.isEmpty() || countOf(signature(focused.written().orEmpty()), tail) > before
        Log.i(TAG, if (pasted) "pasted into the focused field" else "paste did not show up in the field")
        return pasted
    }

    private fun copyToClipboard(text: String) {
        val clip = ClipData.newPlainText("Dictation", text)
        clip.description.extras = android.os.PersistableBundle().apply {
            putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    private fun dp(value: Float) = value * resources.displayMetrics.density

    companion object {
        private const val MAX_RECORDING_MILLIS = 5 * 60 * 1000L
        private const val CONTEXT_CHARS = 300
        private const val SILENCE_PEAK = 250 // out of 32767; below this the mic gave us nothing
        private const val TYPED_CHECK_CHARS = 24
        private const val TYPED_CHECK_TRIES = 6
        private const val TYPED_CHECK_STEP_MILLIS = 120L

        /** The lock screen and call screens: fields there are PINs and dial pads. */
        private val BLOCKED_PACKAGES = setOf(
            "com.android.systemui",
            "com.android.dialer",
            "com.google.android.dialer",
            "com.android.incallui",
        )
    }
}

/**
 * What the person wrote in a field. An empty field reports its placeholder ("Message") as its
 * text, which is not something anyone wrote, so it counts as empty.
 */
internal fun AccessibilityNodeInfo.written(): String? {
    val shown = text?.toString() ?: return null
    return if (isShowingHintText || (shown.isNotEmpty() && shown == hintText?.toString())) "" else shown
}
