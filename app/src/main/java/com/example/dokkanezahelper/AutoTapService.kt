package com.example.dokkanezahelper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.widget.PopupMenu
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

class AutoTapService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var isEnabledByUser = false
    private var isPausedByUser = false
    private var isSequencePickerOpen = false
    private var visibleScreenText = "OCR in attesa di Fight"
    private var screenshotScanBusy = false
    private var ocrStepIndex = 0
    private var waitingForTransitionFrom: OcrStep? = null
    private var pendingStepTap: Runnable? = null
    private var retriesForCurrentStep = 0
    private var pendingTapStepNumber = 0
    private var activeSequenceId = SequenceRepository.BUILT_IN_ID
    private var activeSequenceName = SequenceRepository.BUILT_IN_NAME
    private var activeSequenceNumber = 1
    private var activeCustomSequence: CustomSequence? = null
    private var sequenceTagView: TextView? = null
    private val sequencePreferencesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SequenceRepository.SELECTED_SEQUENCE_KEY || key == SequenceRepository.SEQUENCES_KEY) {
            handler.post {
                loadSelectedSequence()
                updateToggleAppearance()
            }
        }
    }
    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private var windowManager: WindowManager? = null
    private var overlayContainer: LinearLayout? = null
    private var toggleButton: Button? = null
    private var pauseButton: Button? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var closeTarget: TextView? = null
    private var tapMarker: TextView? = null
    private var tapMarkerParams: WindowManager.LayoutParams? = null
    private var hideTapMarkerRunnable: Runnable? = null

    private data class OcrStep(
        val label: String,
        val screenPatterns: List<Regex>,
        val tapPattern: Regex? = null,
        val tapScreenCenter: Boolean = false,
        val tapDelayMs: Long = 0L
    ) {
        fun isVisible(screenText: String): Boolean = screenPatterns.all { it.containsMatchIn(screenText) }
    }

    private val builtInSteps = listOf(
        OcrStep("Fight", listOf(Regex("\\bFIGHT\\b", RegexOption.IGNORE_CASE)), Regex("\\bFIGHT\\b", RegexOption.IGNORE_CASE)),
        OcrStep("Start", listOf(Regex("\\bSTART!?\\b", RegexOption.IGNORE_CASE)), Regex("\\bSTART!?\\b", RegexOption.IGNORE_CASE)),
        OcrStep(
            "Bonus Dragon Stone",
            listOf(Regex("DRAGON\\s+STONE|BONUS", RegexOption.IGNORE_CASE)),
            tapScreenCenter = true
        ),
        OcrStep(
            "OK ricompense",
            listOf(Regex("\\bOK\\b", RegexOption.IGNORE_CASE)),
            Regex("\\bOK\\b", RegexOption.IGNORE_CASE)
        ),
        OcrStep(
            "OK richiesta amico",
            listOf(Regex("FRIEND", RegexOption.IGNORE_CASE), Regex("\\bOK\\b", RegexOption.IGNORE_CASE)),
            Regex("\\bOK\\b", RegexOption.IGNORE_CASE)
        ),
        OcrStep(
            "Next level",
            listOf(Regex("GO\\s+TO\\s+THE\\s+NEXT\\s+LEVEL|NEXT\\s+LEVEL", RegexOption.IGNORE_CASE)),
            tapScreenCenter = true,
            tapDelayMs = 3000L
        )
    )
    private var ocrSteps = builtInSteps

    private fun loadSelectedSequence() {
        val selectedId = SequenceRepository.getSelectedId(this)
        val customSequences = SequenceRepository.all(this)
        val customSequence = customSequences.firstOrNull { it.id == selectedId }
        if (selectedId == activeSequenceId &&
            (selectedId == SequenceRepository.BUILT_IN_ID || customSequence == activeCustomSequence)
        ) return

        if (customSequence == null) {
            activeSequenceId = SequenceRepository.BUILT_IN_ID
            activeSequenceName = SequenceRepository.BUILT_IN_NAME
            activeSequenceNumber = 1
            activeCustomSequence = null
            ocrSteps = builtInSteps
            SequenceRepository.select(this, activeSequenceId)
        } else {
            activeSequenceId = customSequence.id
            activeSequenceName = customSequence.name
            activeSequenceNumber = customSequences.indexOf(customSequence) + 2
            activeCustomSequence = customSequence
            ocrSteps = customSequence.actions.map { action ->
                val phrasePattern = action.screenText.trim()
                    .split(Regex("\\s+"))
                    .joinToString("\\s+") { Regex.escape(it) }
                    .toRegex(RegexOption.IGNORE_CASE)
                OcrStep(
                    label = action.screenText,
                    screenPatterns = listOf(phrasePattern),
                    tapPattern = if (action.tapCenter) null else phrasePattern,
                    tapScreenCenter = action.tapCenter,
                    tapDelayMs = action.delaySeconds * 1000L
                )
            }
        }

        ocrStepIndex = 0
        waitingForTransitionFrom = null
        cancelPendingStepTap()
        updateToggleAppearance()
    }

    private val tapRunnable = object : Runnable {
        override fun run() {
            if (!shouldRunLoop()) return
            captureAndRecognizeScreen()
            handler.postDelayed(this, 1200L)
        }
    }

    private fun shouldRunLoop(): Boolean = isEnabledByUser && !isPausedByUser && !isSequencePickerOpen

    override fun onServiceConnected() {
        super.onServiceConnected()
        isEnabledByUser = getSharedPreferences("eza_prefs", Context.MODE_PRIVATE)
            .getBoolean("automation_enabled", false)
        getSharedPreferences(SequenceRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(sequencePreferencesListener)
        loadSelectedSequence()
        showFloatingButton()
        updateToggleAppearance()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    private fun captureAndRecognizeScreen() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            visibleScreenText = "OCR richiede Android 11+"
            updateToggleAppearance()
            handler.removeCallbacks(tapRunnable)
            return
        }
        if (screenshotScanBusy) return
        screenshotScanBusy = true

        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val hardwareBuffer = screenshot.hardwareBuffer
                val hardwareBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, screenshot.colorSpace)
                val bitmap = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                hardwareBuffer.close()

                if (bitmap == null) {
                    screenshotScanBusy = false
                    visibleScreenText = "Screenshot non disponibile"
                    updateToggleAppearance()
                    return
                }

                textRecognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { recognizedText ->
                        val debugBounds = getToggleOverlayBounds()
                        val visibleLines = recognizedText.textBlocks
                            .asSequence()
                            .flatMap { it.lines.asSequence() }
                            .filter { line ->
                                val bounds = line.boundingBox
                                bounds != null && (debugBounds == null || !Rect.intersects(bounds, debugBounds))
                            }
                            .toList()
                        val screenText = visibleLines.joinToString("\n") { it.text }
                        visibleScreenText = screenText.replace('\n', ' ').take(100)
                            .ifBlank { "Nessun testo OCR visibile" }
                        updateToggleAppearance()
                        if (!shouldRunLoop()) return@addOnSuccessListener

                        val step = ocrSteps[ocrStepIndex]
                        val previousStep = waitingForTransitionFrom
                        val nextScreenFound = step.isVisible(screenText)
                        if (!nextScreenFound && previousStep != null && previousStep.isVisible(screenText)) {
                            if (pendingStepTap != null) {
                                visibleScreenText = "Attendo il tap su ${previousStep.label}"
                                updateToggleAppearance()
                                return@addOnSuccessListener
                            }
                            val retryPoint = findTapPoint(previousStep, visibleLines, bitmap)
                            if (retryPoint != null) {
                                retriesForCurrentStep++
                                scheduleStepTap(previousStep, retryPoint, pendingTapStepNumber, bitmap.width, bitmap.height)
                            } else {
                                visibleScreenText = "Attendo posizione per: ${previousStep.label}"
                                updateToggleAppearance()
                            }
                            return@addOnSuccessListener
                        }
                        cancelPendingStepTap()
                        waitingForTransitionFrom = null
                        retriesForCurrentStep = 0

                        if (step.isVisible(screenText) && shouldRunLoop()) {
                            val tapPoint = findTapPoint(step, visibleLines, bitmap)
                            if (tapPoint == null) {
                                visibleScreenText = "Rilevato ${step.label}, posizione non disponibile"
                                updateToggleAppearance()
                                return@addOnSuccessListener
                            }

                            waitingForTransitionFrom = step
                            retriesForCurrentStep = 0
                            pendingTapStepNumber = ocrStepIndex + 1
                            ocrStepIndex = (ocrStepIndex + 1) % ocrSteps.size
                            scheduleStepTap(step, tapPoint, pendingTapStepNumber, bitmap.width, bitmap.height)
                        } else if (shouldRunLoop()) {
                            val recognizedSummary = screenText.replace('\n', ' ').take(70)
                                .ifBlank { "nessun testo leggibile" }
                            visibleScreenText = "Attendo ${step.label}; OCR: $recognizedSummary"
                            updateToggleAppearance()
                        }
                    }
                    .addOnFailureListener { error ->
                        visibleScreenText = "Errore OCR: ${error.localizedMessage ?: "sconosciuto"}"
                        if (BuildConfig.DEBUG) Log.e("AutoTapService", "OCR failed", error)
                        updateToggleAppearance()
                    }
                    .addOnCompleteListener {
                        bitmap.recycle()
                        screenshotScanBusy = false
                    }
            }

            override fun onFailure(errorCode: Int) {
                screenshotScanBusy = false
                visibleScreenText = "Screenshot fallito: $errorCode"
                if (BuildConfig.DEBUG) Log.w("AutoTapService", "Screenshot failed: $errorCode")
                updateToggleAppearance()
            }
        })
    }

    private fun scheduleStepTap(
        step: OcrStep,
        point: Pair<Float, Float>,
        stepNumber: Int,
        screenWidth: Int,
        screenHeight: Int
    ) {
        if (step.tapDelayMs <= 0L) {
            visibleScreenText = "Tap su ${step.label}; attendo la schermata successiva"
            updateToggleAppearance()
            performTap(point.first, point.second, stepNumber, screenWidth, screenHeight)
            return
        }

        visibleScreenText = "${step.label}: tap tra ${step.tapDelayMs / 1000} secondi"
        updateToggleAppearance()
        pendingStepTap = Runnable {
            pendingStepTap = null
            if (shouldRunLoop() && waitingForTransitionFrom == step) {
                visibleScreenText = "Tap su ${step.label}; attendo la schermata successiva"
                updateToggleAppearance()
                performTap(point.first, point.second, stepNumber, screenWidth, screenHeight)
            }
        }
        handler.postDelayed(pendingStepTap!!, step.tapDelayMs)
    }

    private fun cancelPendingStepTap() {
        pendingStepTap?.let(handler::removeCallbacks)
        pendingStepTap = null
    }

    private fun findTapPoint(
        step: OcrStep,
        visibleLines: List<com.google.mlkit.vision.text.Text.Line>,
        bitmap: Bitmap
    ): Pair<Float, Float>? {
        if (step.tapScreenCenter) return Pair(bitmap.width / 2f, bitmap.height / 2f)
        val targetLine = step.tapPattern?.let { pattern ->
            visibleLines.firstOrNull { pattern.containsMatchIn(it.text) }
        }
        val bounds = targetLine?.boundingBox ?: return null
        return Pair(bounds.exactCenterX(), bounds.exactCenterY())
    }

    private fun syncLoopState() {
        handler.removeCallbacks(tapRunnable)
        if (shouldRunLoop()) {
            handler.post(tapRunnable)
        } else {
            cancelPendingStepTap()
        }
    }

    private fun toggleAutomation() {
        isEnabledByUser = !isEnabledByUser
        isPausedByUser = false
        getSharedPreferences("eza_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("automation_enabled", isEnabledByUser)
            .apply()

        if (isEnabledByUser) {
            ocrStepIndex = 0
            waitingForTransitionFrom = null
            visibleScreenText = "OCR in attesa di Fight"
        }
        updateToggleAppearance()
        syncLoopState()
    }

    private fun togglePause() {
        if (!isEnabledByUser) return
        isPausedByUser = !isPausedByUser
        updateToggleAppearance()
        syncLoopState()
    }

    private fun closeHelper() {
        getSharedPreferences("eza_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("automation_enabled", false)
            .apply()
        isEnabledByUser = false
        isPausedByUser = false
        syncLoopState()
        disableSelf()
    }

    private fun showCloseTarget() {
        val wm = windowManager ?: return
        closeTarget?.let {
            it.visibility = View.VISIBLE
            return
        }

        val density = resources.displayMetrics.density
        val target = TextView(this).apply {
            text = "×"
            contentDescription = getString(R.string.auto_accessibility_close)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 34f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(190, 42, 52))
                setStroke((2 * density).toInt(), Color.WHITE)
            }
        }
        val params = WindowManager.LayoutParams(
            (58 * density).toInt(),
            (58 * density).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (64 * density).toInt()
        }
        closeTarget = target
        wm.addView(target, params)
    }

    private fun hideCloseTarget() {
        closeTarget?.visibility = View.INVISIBLE
    }

    private fun isButtonOverCloseTarget(button: View): Boolean {
        val target = closeTarget ?: return false
        if (target.visibility != View.VISIBLE || button.width <= 0 || target.width <= 0) return false
        val buttonLocation = IntArray(2)
        val targetLocation = IntArray(2)
        button.getLocationOnScreen(buttonLocation)
        target.getLocationOnScreen(targetLocation)
        val buttonCenterX = buttonLocation[0] + button.width / 2
        val buttonCenterY = buttonLocation[1] + button.height / 2
        return buttonCenterX in targetLocation[0] until (targetLocation[0] + target.width) &&
            buttonCenterY in targetLocation[1] until (targetLocation[1] + target.height)
    }

    private fun updateToggleAppearance() {
        sequenceTagView?.apply {
            text = if (activeSequenceId == SequenceRepository.BUILT_IN_ID) {
                getString(R.string.auto_sequence_tag)
            } else {
                getString(R.string.custom_sequence_tag, activeSequenceNumber)
            }
            contentDescription = getString(R.string.auto_sequence_active, activeSequenceName)
        }
        toggleButton?.apply {
            when {
                !isEnabledByUser -> {
                    text = getString(R.string.auto_start)
                    contentDescription = getString(R.string.auto_accessibility_start)
                    setTextColor(Color.WHITE)
                    setBackgroundResource(R.drawable.bg_auto_off)
                }
                isPausedByUser -> {
                    text = getString(R.string.auto_paused)
                    contentDescription = getString(R.string.auto_accessibility_paused)
                    setTextColor(Color.rgb(16, 21, 34))
                    setBackgroundResource(R.drawable.bg_auto_pause)
                }
                else -> {
                    text = getString(R.string.auto_active)
                    contentDescription = getString(R.string.auto_accessibility_active)
                    setTextColor(Color.WHITE)
                    setBackgroundResource(R.drawable.bg_auto_on)
                }
            }
        }
        pauseButton?.apply {
            text = getString(if (isPausedByUser) R.string.auto_resume else R.string.auto_pause)
            contentDescription = getString(if (isPausedByUser) R.string.auto_accessibility_resume else R.string.auto_accessibility_pause)
            isEnabled = isEnabledByUser
            alpha = if (isEnabledByUser) 1f else 0.55f
            setTextColor(if (isPausedByUser) Color.WHITE else Color.rgb(16, 21, 34))
            setBackgroundResource(if (isPausedByUser) R.drawable.bg_auto_on else R.drawable.bg_auto_pause)
        }
    }

    private fun showFloatingButton() {
        if (overlayContainer != null) return
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 220
        }
        overlayParams = params

        val density = resources.displayMetrics.density
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = AppCompatResources.getDrawable(this@AutoTapService, R.drawable.bg_dokkan_control_dock)
            setPadding((5 * density).toInt(), (5 * density).toInt(), (5 * density).toInt(), (5 * density).toInt())
        }

        val sequenceTag = TextView(this).apply {
            text = getString(R.string.auto_sequence_tag)
            contentDescription = getString(R.string.auto_sequence_choose)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(16, 21, 34))
            textSize = 8f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = AppCompatResources.getDrawable(this@AutoTapService, R.drawable.bg_dokkan_badge)
            setOnClickListener { showSequencePicker(this) }
        }

        val button = Button(this).apply {
            text = getString(R.string.auto_start)
            contentDescription = getString(R.string.auto_accessibility_start)
            setTextColor(Color.WHITE)
            textSize = 10f
            isAllCaps = false
            minWidth = 0
            minHeight = 0
            gravity = Gravity.CENTER
            setPadding((8 * density).toInt(), (5 * density).toInt(), (8 * density).toInt(), (5 * density).toInt())
            elevation = 4 * density
            setBackgroundResource(R.drawable.bg_auto_off)
            setOnClickListener { toggleAutomation() }
        }
        val pause = Button(this).apply {
            text = getString(R.string.auto_pause)
            contentDescription = getString(R.string.auto_accessibility_pause)
            setTextColor(Color.rgb(16, 21, 34))
            textSize = 18f
            isAllCaps = false
            gravity = Gravity.CENTER
            minWidth = (40 * density).toInt()
            minHeight = (40 * density).toInt()
            setPadding(0, 0, 0, 0)
            elevation = 4 * density
            setBackgroundResource(R.drawable.bg_auto_pause)
            setOnClickListener { togglePause() }
        }
        controls.addView(sequenceTag, LinearLayout.LayoutParams(
            (34 * density).toInt(),
            (36 * density).toInt()
        ).apply { marginEnd = (5 * density).toInt() })
        controls.addView(button, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            (36 * density).toInt()
        ).apply { marginEnd = (5 * density).toInt() })
        controls.addView(pause, LinearLayout.LayoutParams(
            (40 * density).toInt(),
            (40 * density).toInt()
        ))

        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var moved = false
        var longPressTriggered = false
        var closeDragArmed = false
        var longPressRunnable: Runnable? = null

        button.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    longPressTriggered = false
                    closeDragArmed = false
                    longPressRunnable?.let(handler::removeCallbacks)
                    longPressRunnable = Runnable {
                        if (!moved) {
                            longPressTriggered = true
                            closeDragArmed = true
                            showCloseTarget()
                        }
                    }.also { handler.postDelayed(it, 550L) }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        if (!closeDragArmed) longPressRunnable?.let(handler::removeCallbacks)
                    }
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager?.updateViewLayout(controls, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    longPressRunnable?.let(handler::removeCallbacks)
                    longPressRunnable = null
                    if (closeDragArmed && isButtonOverCloseTarget(button)) {
                        closeHelper()
                    } else if (!moved && !longPressTriggered) {
                        button.performClick()
                    }
                    hideCloseTarget()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    longPressRunnable?.let(handler::removeCallbacks)
                    longPressRunnable = null
                    hideCloseTarget()
                    true
                }
                else -> false
            }
        }

        toggleButton = button
        pauseButton = pause
        sequenceTagView = sequenceTag
        overlayContainer = controls
        windowManager?.addView(controls, params)
        updateToggleAppearance()
    }

    private fun showSequencePicker(anchor: View) {
        isSequencePickerOpen = true
        syncLoopState()
        val sequences = listOf(SequenceRepository.BUILT_IN_ID to SequenceRepository.BUILT_IN_NAME) +
            SequenceRepository.all(this).map { it.id to it.name }
        val popup = PopupMenu(this, anchor)
        sequences.forEachIndexed { index, (_, name) -> popup.menu.add(0, index, index, name) }
        popup.setOnDismissListener {
            isSequencePickerOpen = false
            syncLoopState()
        }
        popup.setOnMenuItemClickListener { item: MenuItem ->
            val selected = sequences.getOrNull(item.itemId) ?: return@setOnMenuItemClickListener false
            SequenceRepository.select(this, selected.first)
            loadSelectedSequence()
            true
        }
        popup.show()
    }

    private fun performTap(x: Float, y: Float, stepNumber: Int, screenWidth: Int, screenHeight: Int) {
        if (BuildConfig.DEBUG) {
            showTapMarker(x, y, stepNumber)
            Log.d("AutoTapService", "Tap step=$stepNumber at (${x.toInt()}, ${y.toInt()}) on ${screenWidth}x$screenHeight")
        }
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 120L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (BuildConfig.DEBUG) Log.d("AutoTapService", "Tap step=$stepNumber completed")
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (BuildConfig.DEBUG) Log.w("AutoTapService", "Tap step=$stepNumber cancelled")
            }
        }, handler)
    }

    private fun showTapMarker(x: Float, y: Float, stepNumber: Int) {
        val wm = windowManager ?: return
        val density = resources.displayMetrics.density
        val size = (32 * density).toInt()
        val marker = tapMarker ?: TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 11f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(220, 211, 47, 47))
                setStroke((2 * density).toInt(), Color.WHITE)
            }
        }.also {
            tapMarker = it
            tapMarkerParams = WindowManager.LayoutParams(
                size,
                size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            wm.addView(it, tapMarkerParams)
        }

        val params = tapMarkerParams ?: return
        marker.text = stepNumber.toString()
        marker.visibility = View.VISIBLE
        params.x = x.toInt() - size / 2
        params.y = y.toInt() - size / 2
        wm.updateViewLayout(marker, params)

        hideTapMarkerRunnable?.let(handler::removeCallbacks)
        hideTapMarkerRunnable = Runnable { marker.visibility = View.INVISIBLE }
        handler.postDelayed(hideTapMarkerRunnable!!, 1200L)
    }

    private fun getToggleOverlayBounds(): Rect? {
        val controls = overlayContainer ?: return null
        if (controls.width <= 0 || controls.height <= 0) return null
        val location = IntArray(2)
        controls.getLocationOnScreen(location)
        return Rect(
            location[0],
            location[1],
            location[0] + controls.width,
            location[1] + controls.height
        )
    }

    private fun getScreenSize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            Pair(bounds.width(), bounds.height())
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            Pair(metrics.widthPixels, metrics.heightPixels)
        }
    }

    override fun onInterrupt() {
        handler.removeCallbacks(tapRunnable)
        cancelPendingStepTap()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tapRunnable)
        cancelPendingStepTap()
        hideTapMarkerRunnable?.let(handler::removeCallbacks)
        textRecognizer.close()
        getSharedPreferences(SequenceRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(sequencePreferencesListener)
        overlayContainer?.let { windowManager?.removeView(it) }
        overlayContainer = null
        closeTarget?.let { windowManager?.removeView(it) }
        closeTarget = null
        tapMarker?.let { windowManager?.removeView(it) }
        toggleButton = null
        pauseButton = null
        sequenceTagView = null
        tapMarker = null
    }
}