package io.kuryx.pulse.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
    private val onConfigChanged: (OverlayConfig) -> Unit
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootView: LinearLayout? = null
    private var dotView: View? = null
    private var primaryText: TextView? = null
    private var secondaryText: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentConfig = OverlayConfig()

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
        topRow.addView(dot, dotParams)

        val mainTv = TextView(context).apply {
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * config.textScale)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            text = "0.0 FPS · 0.00 W"
            includeFontPadding = false
        }
        topRow.addView(mainTv)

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

        container.setOnTouchListener { _, event ->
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
        secondaryText?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f * config.textScale)
            visibility = if (config.compactMode) View.GONE else View.VISIBLE
        }
        params.flags = buildFlags(config.locked)
        runCatching { windowManager.updateViewLayout(container, params) }
    }

    fun updateSample(sample: TelemetrySample, rec: ActiveRecordingState) {
        if (!isAttached) return
        val mainTv = primaryText ?: return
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

        val recBadge = if (rec.isRecording) {
            val sec = if (rec.plannedDurationSec > 0) {
                (rec.plannedDurationSec - rec.elapsedSec).coerceAtLeast(0)
            } else {
                rec.elapsedSec
            }
            val mm = sec / 60
            val ss = sec % 60
            String.format(Locale.US, " · REC %02d:%02d", mm, ss)
        } else {
            ""
        }

        mainTv.text = "$fpsText FPS · ${wattText} W · ${tempText}°C$recBadge"

        if (!currentConfig.compactMode) {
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

    fun hide() {
        val container = rootView ?: return
        if (isAttached) {
            runCatching { windowManager.removeViewImmediate(container) }
        }
        rootView = null
        dotView = null
        primaryText = null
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
