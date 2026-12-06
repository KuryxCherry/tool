package io.kuryx.pulse.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import io.kuryx.pulse.core.ActiveRecordingState
import io.kuryx.pulse.core.OverlayConfig
import io.kuryx.pulse.core.TelemetrySample
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class FloatingHudView(
    private val context: Context,
    private val onTapToggleRecord: () -> Unit,
    private val onCloseHud: () -> Unit,
    private val onConfigChanged: (OverlayConfig) -> Unit
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootView: LinearLayout? = null
    private var dotView: View? = null
    private var primaryText: TextView? = null
    private var statusTagText: TextView? = null
    private var closeButton: TextView? = null
    private var secondaryText: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentConfig = OverlayConfig()

    private var lastSample: TelemetrySample? = null
    private var lastRecState: ActiveRecordingState = ActiveRecordingState()
    private var savedFeedbackUntilMs: Long = 0L
    private var resetFeedbackRunnable: Runnable? = null

    @Volatile
    var isAttached: Boolean = false
        private set

    fun canDrawOverlay(): Boolean = Settings.canDrawOverlays(context)

    @SuppressLint("ClickableViewAccessibility")
    fun show(config: OverlayConfig) {
        currentConfig = config
        if (!canDrawOverlay()) return
        if (isAttached) {
            applyConfig(config)
            return
        }

        val density = context.resources.displayMetrics.density
        val padH = (12f * density).roundToInt()
        val padV = (7f * density).roundToInt()
        val dotSize = (8f * density).roundToInt()
        val dotGap = (8f * density).roundToInt()

        val bgColor = resolveColor(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) android.R.color.system_neutral1_900 else 0,
            Color.parseColor("#161922")
        )
        val strokeColor = resolveColor(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) android.R.color.system_accent1_300 else 0,
            Color.parseColor("#8AB4F8")
        )
        val textColor = resolveColor(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) android.R.color.system_neutral1_50 else 0,
            Color.parseColor("#F1F3F4")
        )
        val subTextColor = resolveColor(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) android.R.color.system_neutral2_200 else 0,
            Color.parseColor("#B8C0CC")
        )

        val bgDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f * density
            setColor(bgColor)
            setStroke((1f * density).roundToInt(), applyAlpha(strokeColor, 90))
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = bgDrawable
            setPadding(padH, padV, padH, padV)
            alpha = config.alpha
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dragArea = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dotDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#4DD0A7"))
        }
        val dot = View(context).apply {
            background = dotDrawable
        }
        val dotParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
            marginEnd = dotGap
        }
        dragArea.addView(dot, dotParams)

        val mainTv = TextView(context).apply {
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * config.textScale)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            text = "正在采集..."
            includeFontPadding = false
        }
        dragArea.addView(mainTv)

        val tagBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 8f * density
            setColor(Color.argb(44, 255, 255, 255))
        }
        val tagTv = TextView(context).apply {
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f * config.textScale)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            text = "点按记录"
            background = tagBg
            includeFontPadding = false
            setPadding(
                (6f * density).roundToInt(),
                (2f * density).roundToInt(),
                (6f * density).roundToInt(),
                (2f * density).roundToInt()
            )
        }
        val tagParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginStart = (6f * density).roundToInt()
        }
        dragArea.addView(tagTv, tagParams)

        val closeTv = TextView(context).apply {
            setTextColor(subTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * config.textScale)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            text = "×"
            includeFontPadding = false
            gravity = Gravity.CENTER
            visibility = if (config.locked) View.GONE else View.VISIBLE
            setPadding(
                (8f * density).roundToInt(),
                (1f * density).roundToInt(),
                (2f * density).roundToInt(),
                (1f * density).roundToInt()
            )
            setOnClickListener {
                if (!currentConfig.locked) {
                    onCloseHud()
                }
            }
        }

        topRow.addView(dragArea)
        topRow.addView(closeTv)

        val subTv = TextView(context).apply {
            setTextColor(subTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f * config.textScale)
            fontFeatureSettings = "tnum"
            includeFontPadding = false
            visibility = if (config.compactMode) View.GONE else View.VISIBLE
            setPadding(0, (2f * density).roundToInt(), 0, 0)
        }

        container.addView(topRow)
        container.addView(subTv)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            buildFlags(config.locked),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = config.posX
            y = config.posY
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var downTime = 0L

        dragArea.setOnTouchListener { _, event ->
            if (currentConfig.locked) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    downTime = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > 8f || abs(dy) > 8f) {
                        moved = true
                        params.x = (startX + dx).roundToInt().coerceAtLeast(0)
                        params.y = (startY + dy).roundToInt().coerceAtLeast(0)
                        runCatching { windowManager.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val updated = currentConfig.copy(posX = params.x, posY = params.y)
                        currentConfig = updated
                        onConfigChanged(updated)
                    } else {
                        val heldMs = System.currentTimeMillis() - downTime
                        if (heldMs >= 450L) {
                            val updated = currentConfig.copy(compactMode = !currentConfig.compactMode)
                            currentConfig = updated
                            applyConfig(updated)
                            onConfigChanged(updated)
                        } else {
                            onTapToggleRecord()
                        }
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager.addView(container, params)
            rootView = container
            dotView = dot
            primaryText = mainTv
            statusTagText = tagTv
            closeButton = closeTv
            secondaryText = subTv
            layoutParams = params
            isAttached = true
        }
    }

    fun applyConfig(config: OverlayConfig) {
        currentConfig = config
        val container = rootView ?: return
        val params = layoutParams ?: return
        container.alpha = config.alpha
        primaryText?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * config.textScale)
        statusTagText?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f * config.textScale)
        closeButton?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * config.textScale)
            visibility = if (config.locked) View.GONE else View.VISIBLE
        }
        secondaryText?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f * config.textScale)
            visibility = if (config.compactMode) View.GONE else View.VISIBLE
        }
        params.flags = buildFlags(config.locked)
        runCatching { windowManager.updateViewLayout(container, params) }
    }

    fun showSavedFeedback(avgFps: Double, avgPowerW: Double) {
        if (!isAttached) return
        val container = rootView ?: return
        val mainTv = primaryText ?: return
        val tagTv = statusTagText
        val dotDrawable = dotView?.background as? GradientDrawable

        resetFeedbackRunnable?.let { container.removeCallbacks(it) }
        savedFeedbackUntilMs = SystemClock.elapsedRealtime() + 2000L

        dotDrawable?.setColor(Color.parseColor("#60A5FA"))
        val fpsLabel = if (avgFps > 0.0) String.format(Locale.US, "%.1f", avgFps) else "--"
        mainTv.text = String.format(Locale.US, "已保存 · %s FPS · %.2f W", fpsLabel, avgPowerW)
        tagTv?.apply {
            visibility = View.VISIBLE
            text = "完成"
            (background as? GradientDrawable)?.setColor(Color.argb(80, 59, 130, 246))
        }

        val restoreRunnable = Runnable {
            savedFeedbackUntilMs = 0L
            val s = lastSample
            if (isAttached && s != null) {
                updateSample(s, lastRecState)
            }
        }
        resetFeedbackRunnable = restoreRunnable
        container.postDelayed(restoreRunnable, 2050L)
    }

    fun updateSample(sample: TelemetrySample, rec: ActiveRecordingState) {
        lastSample = sample
        lastRecState = rec
        if (!isAttached) return
        if (!rec.isRecording && SystemClock.elapsedRealtime() < savedFeedbackUntilMs) {
            return
        }

        val mainTv = primaryText ?: return
        val tagTv = statusTagText
        val subTv = secondaryText ?: return
        val dotDrawable = dotView?.background as? GradientDrawable

        val dotColor = when {
            rec.isRecording -> Color.parseColor("#FF6B6B")
            sample.isCharging -> Color.parseColor("#FBBF24")
            else -> Color.parseColor("#4DD0A7")
        }
        dotDrawable?.setColor(dotColor)

        val fpsText = if (sample.fps > 0.0) {
            String.format(Locale.US, "%.1f", sample.fps)
        } else {
            "--"
        }
        val wattText = String.format(Locale.US, "%.2f", sample.powerW)
        val tempText = String.format(Locale.US, "%.1f", sample.batteryTempC)

        if (rec.isRecording) {
            val sec = if (rec.plannedDurationSec > 0) {
                (rec.plannedDurationSec - rec.elapsedSec).coerceAtLeast(0)
            } else {
                rec.elapsedSec
            }
            val mm = sec / 60
            val ss = sec % 60
            mainTv.text = String.format(Locale.US, "%s FPS · %s W · REC %02d:%02d", fpsText, wattText, mm, ss)
            tagTv?.apply {
                visibility = View.VISIBLE
                text = "停止"
                (background as? GradientDrawable)?.setColor(Color.argb(120, 239, 68, 68))
            }
        } else {
            mainTv.text = "$fpsText FPS · ${wattText} W · ${tempText}°C"
            tagTv?.apply {
                visibility = View.VISIBLE
                text = "点按记录"
                (background as? GradientDrawable)?.setColor(Color.argb(44, 255, 255, 255))
            }
        }

        if (!currentConfig.compactMode) {
            if (sample.cpuFreqMhz.isNotEmpty() || sample.gpuFreqMhz > 0) {
                val cpuText = if (sample.cpuFreqMhz.isNotEmpty()) {
                    val freqStr = sample.cpuFreqMhz.joinToString("/") { mhz ->
                        if (mhz > 0) String.format(Locale.US, "%.1f", mhz / 1000.0) else "-"
                    }
                    "CPU ${freqStr}G"
                } else {
                    ""
                }
                val gpuText = if (sample.gpuFreqMhz > 0) {
                    "GPU ${sample.gpuFreqMhz}M ${sample.gpuLoadPct.roundToInt()}%"
                } else {
                    ""
                }
                val socText = if (sample.socTempC > 0.0) {
                    String.format(Locale.US, "SoC %.0f°C", sample.socTempC)
                } else {
                    ""
                }
                val parts = listOf(cpuText, gpuText, socText).filter { it.isNotEmpty() }
                subTv.text = parts.joinToString(" · ")
            } else {
                val curText = String.format(Locale.US, "%.0f", abs(sample.currentMa))
                val voltText = String.format(Locale.US, "%.2f", sample.voltageV)
                val socText = if (sample.socTempC > 0.0) {
                    String.format(Locale.US, "%.1f°C", sample.socTempC)
                } else {
                    "--"
                }
                val appName = sample.foregroundLabel.ifBlank { "System" }
                subTv.text = "${curText} mA · ${voltText} V · SoC $socText · $appName"
            }
        }
    }

    fun hide() {
        val container = rootView ?: return
        resetFeedbackRunnable?.let { container.removeCallbacks(it) }
        resetFeedbackRunnable = null
        savedFeedbackUntilMs = 0L
        if (isAttached) {
            runCatching { windowManager.removeViewImmediate(container) }
        }
        rootView = null
        dotView = null
        primaryText = null
        statusTagText = null
        closeButton = null
        secondaryText = null
        layoutParams = null
        isAttached = false
    }

    private fun buildFlags(locked: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (locked) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    private fun resolveColor(resId: Int, fallback: Int): Int {
        if (resId == 0) return fallback
        return runCatching { context.getColor(resId) }.getOrDefault(fallback)
    }

    private fun applyAlpha(color: Int, alpha: Int): Int {
        return (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)
    }
}
