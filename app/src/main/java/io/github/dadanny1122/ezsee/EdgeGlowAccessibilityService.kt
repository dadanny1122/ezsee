package io.github.dadanny1122.ezsee

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.LinearInterpolator

class EdgeGlowAccessibilityService : AccessibilityService() {

    companion object {
        const val ACTION_TRIGGER_GLOW = "io.github.dadanny1122.ezsee.ACTION_TRIGGER_GLOW"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var activeOverlay: View? = null
    private var lastLevel = -1
    private var lastStatus = -1
    private var isTicking = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            triggerWidgetUpdate()
            handler.postDelayed(this, 1000L)
        }
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_TRIGGER_GLOW -> {
                    showRgbEdgeGlow()
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    showRgbEdgeGlow()
                    triggerWidgetUpdate()
                    handler.postDelayed({ triggerWidgetUpdate() }, 2500L)
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    handler.postDelayed({ triggerWidgetUpdate() }, 1000L)
                }
                Intent.ACTION_SCREEN_ON -> {
                    startLiveTick()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    stopLiveTick()
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    if (level != lastLevel || status != lastStatus) {
                        lastLevel = level
                        lastStatus = status
                        triggerWidgetUpdate()
                    }
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val filter = IntentFilter().apply {
            addAction(ACTION_TRIGGER_GLOW)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(powerReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(powerReceiver, filter)
        }

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (pm.isInteractive) {
            startLiveTick()
        } else {
            triggerWidgetUpdate()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        stopLiveTick()
        try { unregisterReceiver(powerReceiver) } catch (_: Exception) {}
        removeOverlay()
    }

    private fun startLiveTick() {
        if (isTicking) return
        isTicking = true
        handler.post(tickRunnable)
    }

    private fun stopLiveTick() {
        isTicking = false
        handler.removeCallbacks(tickRunnable)
    }

    private fun triggerWidgetUpdate() {
        val manager = AppWidgetManager.getInstance(this)
        val ids = manager.getAppWidgetIds(ComponentName(this, GlowWidget::class.java))
        if (ids.isNotEmpty()) {
            val updateIntent = Intent(this, GlowWidget::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            sendBroadcast(updateIntent)
        }
    }

    private fun showRgbEdgeGlow() {
        val wm = windowManager ?: return
        removeOverlay()

        val glowView = RgbEdgeGlowView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        try {
            wm.addView(glowView, params)
            activeOverlay = glowView
            glowView.startAnimation { removeOverlay() }
        } catch (_: Exception) {}
    }

    private fun removeOverlay() {
        activeOverlay?.let { view ->
            try { windowManager?.removeViewImmediate(view) } catch (_: Exception) {}
            activeOverlay = null
        }
    }

    private class RgbEdgeGlowView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val strokePx = 6f * density
        private val cornerPx = 38f * density
        private val colors = intArrayOf(
            Color.RED, Color.MAGENTA, Color.BLUE, Color.CYAN,
            Color.GREEN, Color.YELLOW, Color.RED
        )
        private val matrix = Matrix()
        private var shader: SweepGradient? = null
        private val rect = RectF()
        private var angle = 0f

        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx * 2.2f
            alpha = 110
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val inset = strokePx * 1.2f
            rect.set(inset, inset, w - inset, h - inset)
            shader = SweepGradient(w / 2f, h / 2f, colors, null)
            glowPaint.shader = shader
            corePaint.shader = shader
        }

        override fun onDraw(canvas: Canvas) {
            shader?.let {
                matrix.setRotate(angle, width / 2f, height / 2f)
                it.setLocalMatrix(matrix)
            }
            canvas.drawRoundRect(rect, cornerPx, cornerPx, glowPaint)
            canvas.drawRoundRect(rect, cornerPx, cornerPx, corePaint)
        }

        fun startAnimation(onEnd: () -> Unit) {
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1500L
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val t = anim.animatedFraction
                    angle = t * 540f
                    alpha = when {
                        t < 0.15f -> t / 0.15f
                        t > 0.75f -> (1f - t) / 0.25f
                        else -> 1f
                    }
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        onEnd()
                    }
                })
                start()
            }
        }
    }
}