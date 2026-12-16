package com.example.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

class GhostOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var orbView: FloatingOrbCanvasView? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null

    private var panelOrbView: FloatingOrbCanvasView? = null
    private var panelWaveView: CompanionWaveformView? = null
    private var subTitleText: TextView? = null
    private var statusBadgeText: TextView? = null
    private var detailText: TextView? = null
    private var muteButton: Button? = null
    private var listenButton: Button? = null
    private var pauseButton: Button? = null

    private var longPressActionMode = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        GhostCompanionBus.loadSavedState(this)
        observeCompanionState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAndRemove()
                return START_NOT_STICKY
            }
            ACTION_RESET_POSITION -> {
                val (rx, ry) = GhostCompanionBus.resetPosition(this)
                orbParams?.let { p ->
                    p.x = rx
                    p.y = ry
                    try {
                        orbView?.let { windowManager?.updateViewLayout(it, p) }
                    } catch (_: Exception) {
                    }
                }
            }
            ACTION_TOGGLE_PANEL -> {
                if (panelView == null) showCompactPanel() else hideCompactPanel()
            }
        }

        if (!Settings.canDrawOverlays(this)) {
            GhostCompanionBus.updateState(
                CompanionOrbState.ERROR,
                status = "Overlay permission required",
                error = "Enable 'Display over other apps' in Permission Center to show the Floating Companion."
            )
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        showOrb()
        _isRunning.value = true
        return START_STICKY
    }

    private fun observeCompanionState() {
        serviceScope.launch {
            GhostCompanionBus.orbState.collectLatest { st ->
                orbView?.setCompanionState(st)
                panelOrbView?.setCompanionState(st)
                panelWaveView?.setCompanionState(st)
                refreshCompactPanelContent()
                updateNotificationIfRunning()
            }
        }
        serviceScope.launch {
            GhostCompanionBus.isMicMuted.collectLatest {
                refreshCompactPanelContent()
                updateNotificationIfRunning()
            }
        }
        serviceScope.launch {
            GhostCompanionBus.statusText.collectLatest { refreshCompactPanelContent() }
        }
        serviceScope.launch {
            GhostCompanionBus.errorText.collectLatest { refreshCompactPanelContent() }
        }
        serviceScope.launch {
            GhostCompanionBus.lastTranscript.collectLatest { refreshCompactPanelContent() }
        }
        serviceScope.launch {
            GhostCompanionBus.lastReply.collectLatest { refreshCompactPanelContent() }
        }
        serviceScope.launch {
            GhostCompanionBus.customUserName.collectLatest { refreshCompactPanelContent() }
        }
        serviceScope.launch {
            GhostCompanionBus.rmsLevel.collectLatest { rms ->
                orbView?.setRms(rms)
                panelOrbView?.setRms(rms)
                panelWaveView?.setRms(rms)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOrb() {
        if (orbView != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val density = resources.displayMetrics.density
        val sizePx = (72 * density).toInt()
        val (savedX, savedY) = GhostCompanionBus.loadSavedState(this)

        val orb = FloatingOrbCanvasView(this).apply {
            contentDescription = "GHOST AI Floating Companion Orb"
            setCompanionState(GhostCompanionBus.orbState.value)
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX
            y = savedY
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong().coerceAtLeast(450L)

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var longPressed = false

        val longPressRunnable = Runnable {
            if (!moved) {
                longPressed = true
                longPressActionMode = true
                vibrateShort()
                showCompactPanel(showHideMoveHint = true)
            }
        }

        orb.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    longPressed = false
                    view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90L).start()
                    view.postDelayed(longPressRunnable, longPressTimeout)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                        view.removeCallbacks(longPressRunnable)
                    }
                    if (moved) {
                        val dm = resources.displayMetrics
                        params.x = (initialX + dx).coerceIn(0, (dm.widthPixels - sizePx).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(0, (dm.heightPixels - sizePx).coerceAtLeast(0))
                        try {
                            wm.updateViewLayout(orb, params)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    view.removeCallbacks(longPressRunnable)
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                    if (moved) {
                        snapOrbToNearestEdge(wm, orb, params, sizePx)
                    } else if (!longPressed) {
                        if (panelView == null) showCompactPanel(showHideMoveHint = false)
                        else hideCompactPanel()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.removeCallbacks(longPressRunnable)
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                    true
                }
                else -> false
            }
        }

        wm.addView(orb, params)
        orbView = orb
        orbParams = params
    }

    private fun snapOrbToNearestEdge(
        wm: WindowManager,
        orb: View,
        params: WindowManager.LayoutParams,
        sizePx: Int
    ) {
        val dm = resources.displayMetrics
        val marginPx = (14 * dm.density).toInt()
        val maxX = (dm.widthPixels - sizePx - marginPx).coerceAtLeast(marginPx)
        val targetX = if (params.x + sizePx / 2 < dm.widthPixels / 2) marginPx else maxX
        val startX = params.x

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(startX, targetX).apply {
            duration = 240L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                try {
                    wm.updateViewLayout(orb, params)
                    updatePanelAnchorIfOpen()
                } catch (_: Exception) {
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    GhostCompanionBus.savePosition(this@GhostOverlayService, params.x, params.y)
                    updatePanelAnchorIfOpen()
                }
            })
            start()
        }
    }

    private fun showCompactPanel(showHideMoveHint: Boolean = false) {
        val wm = windowManager ?: return
        if (panelView != null) {
            refreshCompactPanelContent()
            return
        }

        val d = resources.displayMetrics.density
        val pad = (14 * d).toInt()
        val widthPx = (304 * d).toInt()

        val cardBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 22 * d
            setColor(Color.parseColor("#F5111218"))
            setStroke((1.5f * d).toInt(), Color.parseColor("#FFFF173D"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(pad, pad, pad, pad)
            alpha = 0f
            scaleX = 0.90f
            scaleY = 0.90f
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val miniOrb = FloatingOrbCanvasView(this).apply {
            setCompanionState(GhostCompanionBus.orbState.value)
            setRms(GhostCompanionBus.rmsLevel.value)
            layoutParams = LinearLayout.LayoutParams((42 * d).toInt(), (42 * d).toInt()).apply {
                marginEnd = (10 * d).toInt()
            }
        }
        panelOrbView = miniOrb

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(this).apply {
            text = "GHOST ASSISTANT"
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val subTv = TextView(this).apply {
            text = "Hands-Free Companion"
            setTextColor(Color.parseColor("#9BA1B0"))
            textSize = 10.5f
        }
        subTitleText = subTv
        titleCol.addView(titleTv)
        titleCol.addView(subTv)

        val badgeTv = TextView(this).apply {
            textSize = 10f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding((9 * d).toInt(), (4 * d).toInt(), (9 * d).toInt(), (4 * d).toInt())
        }
        statusBadgeText = badgeTv

        headerRow.addView(miniOrb)
        headerRow.addView(titleCol)
        headerRow.addView(badgeTv)
        container.addView(headerRow)

        val waveView = CompanionWaveformView(this).apply {
            setCompanionState(GhostCompanionBus.orbState.value)
            setRms(GhostCompanionBus.rmsLevel.value)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (30 * d).toInt()
            ).apply {
                topMargin = (8 * d).toInt()
            }
        }
        panelWaveView = waveView
        container.addView(waveView)

        val infoTv = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#D6DAE6"))
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (8 * d).toInt(), 0, (10 * d).toInt())
        }
        detailText = infoTv
        container.addView(infoTv)

        if (showHideMoveHint) {
            val hintTv = TextView(this).apply {
                text = "Drag orb anywhere to snap to screen edge, or close overlay below."
                textSize = 11f
                setTextColor(Color.parseColor("#FFFF4567"))
                setPadding(0, 0, 0, (8 * d).toInt())
            }
            container.addView(hintTv)
        }

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnListen = createOverlayButton(label = "Hands-Free", primary = true) {
            when (GhostCompanionBus.orbState.value) {
                CompanionOrbState.PAUSED -> GhostCompanionBus.dispatchResumeListening(this)
                CompanionOrbState.LISTENING -> GhostCompanionBus.dispatchStopListening(this)
                else -> GhostCompanionBus.dispatchStartListening(this)
            }
        }
        listenButton = btnListen

        val btnPause = createOverlayButton(label = "Pause", primary = false) {
            if (GhostCompanionBus.orbState.value == CompanionOrbState.PAUSED) {
                GhostCompanionBus.dispatchResumeListening(this)
            } else {
                GhostCompanionBus.dispatchPauseListening(this)
            }
        }
        pauseButton = btnPause

        row1.addView(btnListen, weightedBtnParams(d, rightMargin = true))
        row1.addView(btnPause, weightedBtnParams(d, rightMargin = false))
        container.addView(row1)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (6 * d).toInt(), 0, 0)
        }
        val btnMute = createOverlayButton(label = "Mute Mic", primary = false) {
            GhostCompanionBus.dispatchToggleMute(this)
        }
        muteButton = btnMute

        val btnOpen = createOverlayButton(label = "Open HUD", primary = false) {
            hideCompactPanel()
            val launch = Intent(this, MainActivity::class.java).apply {
                action = "com.example.action.VOICE"
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(launch)
        }
        row2.addView(btnMute, weightedBtnParams(d, rightMargin = true))
        row2.addView(btnOpen, weightedBtnParams(d, rightMargin = false))
        container.addView(row2)

        val row3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (6 * d).toInt(), 0, 0)
        }
        val btnCollapse = createOverlayButton("Collapse", primary = false) { hideCompactPanel() }
        val btnCloseService = createOverlayButton("Stop Overlay", primary = false, danger = true) {
            stopAndRemove()
        }
        row3.addView(btnCollapse, weightedBtnParams(d, rightMargin = true))
        row3.addView(btnCloseService, weightedBtnParams(d, rightMargin = false))
        container.addView(row3)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val dm = resources.displayMetrics
        val anchorX = (orbParams?.x ?: 24).coerceIn(12, (dm.widthPixels - widthPx - 12).coerceAtLeast(12))
        val anchorY = ((orbParams?.y ?: 260) + (78 * d).toInt()).coerceIn(24, (dm.heightPixels - (320 * d).toInt()).coerceAtLeast(24))

        val pParams = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = anchorX
            y = anchorY
        }

        wm.addView(container, pParams)
        panelView = container
        panelParams = pParams
        container.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(190L)
            .setInterpolator(OvershootInterpolator(0.8f))
            .start()
        refreshCompactPanelContent()
    }

    private fun updatePanelAnchorIfOpen() {
        val pv = panelView ?: return
        val pp = panelParams ?: return
        val op = orbParams ?: return
        val d = resources.displayMetrics.density
        val dm = resources.displayMetrics
        val widthPx = (304 * d).toInt()
        pp.x = op.x.coerceIn(12, (dm.widthPixels - widthPx - 12).coerceAtLeast(12))
        pp.y = (op.y + (78 * d).toInt()).coerceIn(24, (dm.heightPixels - (320 * d).toInt()).coerceAtLeast(24))
        try {
            windowManager?.updateViewLayout(pv, pp)
        } catch (_: Exception) {
        }
    }

    private fun hideCompactPanel() {
        longPressActionMode = false
        panelView?.let { v ->
            try {
                windowManager?.removeView(v)
            } catch (_: Exception) {
            }
        }
        panelView = null
        panelParams = null
        panelOrbView = null
        panelWaveView = null
        subTitleText = null
        statusBadgeText = null
        detailText = null
        muteButton = null
        listenButton = null
        pauseButton = null
    }

    private fun refreshCompactPanelContent() {
        val state = GhostCompanionBus.orbState.value
        val muted = GhostCompanionBus.isMicMuted.value
        val status = GhostCompanionBus.statusText.value
        val err = GhostCompanionBus.errorText.value
        val transcript = GhostCompanionBus.lastTranscript.value
        val reply = GhostCompanionBus.lastReply.value
        val customName = GhostCompanionBus.customUserName.value

        subTitleText?.text = if (customName.isNotBlank()) {
            "Assisting $customName"
        } else {
            "Hands-Free Companion"
        }

        statusBadgeText?.apply {
            text = if (muted && state == CompanionOrbState.IDLE) "MUTED" else state.label
            val color = when {
                state == CompanionOrbState.ERROR || state == CompanionOrbState.PAUSED -> Color.parseColor("#FFFFB74D")
                state == CompanionOrbState.LISTENING || state == CompanionOrbState.THINKING || state == CompanionOrbState.SPEAKING -> Color.parseColor("#FFFF173D")
                muted -> Color.parseColor("#FF8E95A6")
                else -> Color.parseColor("#FF2EE59D")
            }
            setTextColor(color)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)))
                setStroke(2, color)
            }
        }

        detailText?.apply {
            val line = when {
                !err.isNullOrBlank() -> "Error: $err"
                state == CompanionOrbState.LISTENING && transcript.isNotBlank() -> "Heard: \"$transcript\""
                state == CompanionOrbState.SPEAKING && reply.isNotBlank() -> reply
                transcript.isNotBlank() && state == CompanionOrbState.THINKING -> "Processing: \"$transcript\""
                state == CompanionOrbState.IDLE && customName.isNotBlank() ->
                    "Ready for you, $customName. Tap Hands-Free to talk."
                else -> status
            }
            text = line
            setTextColor(
                if (!err.isNullOrBlank()) Color.parseColor("#FFFFB74D")
                else Color.parseColor("#E6E9F0")
            )
        }

        listenButton?.text = when (state) {
            CompanionOrbState.LISTENING -> "Stop"
            CompanionOrbState.PAUSED -> "Resume"
            else -> "Hands-Free"
        }
        pauseButton?.text = if (state == CompanionOrbState.PAUSED) "Resume" else "Pause"
        muteButton?.text = if (muted) "Unmute Mic" else "Mute Mic"
    }

    private fun weightedBtnParams(density: Float, rightMargin: Boolean): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, (40 * density).toInt(), 1f).apply {
            if (rightMargin) marginEnd = (6 * density).toInt()
        }
    }

    private fun createOverlayButton(
        label: String,
        primary: Boolean,
        danger: Boolean = false,
        onClick: () -> Unit
    ): Button {
        val d = resources.displayMetrics.density
        val bgColor = when {
            primary -> Color.parseColor("#FFFF173D")
            danger -> Color.parseColor("#FF3B0D18")
            else -> Color.parseColor("#FF08090D")
        }
        val strokeColor = when {
            primary -> Color.parseColor("#FFFF4567")
            danger -> Color.parseColor("#FFFF173D")
            else -> Color.parseColor("#FF2E3240")
        }
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 11.5f
            setTextColor(Color.WHITE)
            setPadding((6 * d).toInt(), 0, (6 * d).toInt(), 0)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12 * d
                setColor(bgColor)
                setStroke((1f * d).toInt(), strokeColor)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun vibrateShort() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    v.vibrate(45L)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun stopAndRemove() {
        snapAnimator?.cancel()
        hideCompactPanel()
        removeOrb()
        _isRunning.value = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun removeOrb() {
        _isRunning.value = false
        orbView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        orbView = null
        orbParams = null
    }

    override fun onDestroy() {
        snapAnimator?.cancel()
        serviceScope.cancel()
        hideCompactPanel()
        removeOrb()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "GHOST Floating Companion",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private fun updateNotificationIfRunning() {
        if (!_isRunning.value) return
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            301,
            Intent(this, MainActivity::class.java).apply {
                action = "com.example.action.COMPANION"
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val panelIntent = PendingIntent.getService(
            this,
            302,
            Intent(this, GhostOverlayService::class.java).apply { action = ACTION_TOGGLE_PANEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            303,
            Intent(this, GhostOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val state = GhostCompanionBus.orbState.value
        val muted = GhostCompanionBus.isMicMuted.value
        val subtitle = when {
            muted -> "Mic Muted • Tap orb for panel"
            state == CompanionOrbState.ERROR -> GhostCompanionBus.errorText.value ?: "Companion error"
            else -> "State: ${state.label} • Drag to snap, tap for animated panel"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ghost_notification)
            .setLargeIcon(BitmapFactory.decodeResource(resources, R.drawable.ghost_official_logo))
            .setColor(0xFFFF173D.toInt())
            .setContentTitle("GHOST Floating Companion")
            .setContentText(subtitle)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Panel", panelIntent)
            .addAction(0, "Close", stopIntent)
            .build()
    }

    private class CompanionWaveformView(context: Context) : View(context) {
        private var state: CompanionOrbState = CompanionOrbState.IDLE
        private var rms: Float = 0f
        private var phase: Float = 0f

        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                phase = anim.animatedValue as Float
                invalidate()
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (!animator.isStarted) animator.start()
        }

        override fun onDetachedFromWindow() {
            animator.cancel()
            super.onDetachedFromWindow()
        }

        fun setCompanionState(newState: CompanionOrbState) {
            state = newState
            invalidate()
        }

        fun setRms(level: Float) {
            rms = level.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val barCount = 16
            val gap = 6f
            val barW = ((width - gap * (barCount - 1)) / barCount).coerceAtLeast(3f)
            val level = when (state) {
                CompanionOrbState.LISTENING -> rms.coerceAtLeast(0.28f)
                CompanionOrbState.SPEAKING -> rms.coerceAtLeast(0.62f)
                CompanionOrbState.THINKING -> 0.42f
                CompanionOrbState.PAUSED -> 0.08f
                CompanionOrbState.ERROR -> 0.14f
                CompanionOrbState.IDLE -> 0.16f
            }
            for (i in 0 until barCount) {
                val wave = abs(sin((phase * Math.PI * 2.0) + i * 0.55)).toFloat()
                val h = (height * (0.14f + 0.86f * level * wave)).coerceIn(4f, height.toFloat())
                val x = i * (barW + gap)
                val y = (height - h) / 2f
                barPaint.color = when {
                    state == CompanionOrbState.ERROR || state == CompanionOrbState.PAUSED ->
                        Color.parseColor("#FFFFB74D")
                    i % 4 == 0 -> Color.WHITE
                    else -> Color.parseColor("#FFFF173D")
                }
                canvas.drawRoundRect(RectF(x, y, x + barW, y + h), 4f, 4f, barPaint)
            }
        }
    }

    private class FloatingOrbCanvasView(context: Context) : View(context) {
        private var state: CompanionOrbState = CompanionOrbState.IDLE
        private var rms: Float = 0f
        private var phase: Float = 0f

        private val logoBitmap: Bitmap? = try {
            BitmapFactory.decodeResource(resources, R.drawable.ghost_official_logo)
        } catch (_: Exception) {
            null
        }
        private val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val shaderMatrix = Matrix()
        private var shaderInitialized = false

        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                phase = anim.animatedValue as Float
                invalidate()
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (!animator.isStarted) animator.start()
        }

        override fun onDetachedFromWindow() {
            animator.cancel()
            super.onDetachedFromWindow()
        }

        fun setCompanionState(newState: CompanionOrbState) {
            state = newState
            invalidate()
        }

        fun setRms(level: Float) {
            rms = level.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val maxR = min(width, height) / 2f - 4f
            val coreR = maxR * 0.70f

            // Ambient radial neon glow
            val auraAlpha = when (state) {
                CompanionOrbState.LISTENING, CompanionOrbState.SPEAKING -> 145
                CompanionOrbState.THINKING -> 125
                CompanionOrbState.PAUSED -> 55
                else -> 80
            }
            val auraColor = if (state == CompanionOrbState.PAUSED || state == CompanionOrbState.ERROR) {
                Color.argb(auraAlpha, 255, 183, 77)
            } else {
                Color.argb(auraAlpha, 255, 23, 61)
            }
            auraPaint.shader = RadialGradient(
                cx,
                cy,
                maxR,
                intArrayOf(auraColor, Color.TRANSPARENT),
                floatArrayOf(0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, maxR, auraPaint)

            // Ambient outer ring animation per state
            when (state) {
                CompanionOrbState.LISTENING -> {
                    val blink = if (((phase * 4f).toInt() % 2) == 0) 245 else 130
                    val ringR = coreR + (maxR - coreR) * phase
                    glowPaint.color = Color.argb(blink, 255, 23, 61)
                    glowPaint.strokeWidth = 5f
                    canvas.drawCircle(cx, cy, ringR, glowPaint)

                    val ringR2 = coreR + (maxR - coreR) * ((phase + 0.5f) % 1f)
                    glowPaint.color = Color.argb((200 * (1f - ((phase + 0.5f) % 1f))).toInt().coerceIn(30, 220), 255, 69, 103)
                    glowPaint.strokeWidth = 3f
                    canvas.drawCircle(cx, cy, ringR2, glowPaint)
                }
                CompanionOrbState.THINKING -> {
                    val pulse = 0.7f + 0.3f * sin(phase * Math.PI * 2.0).toFloat()
                    glowPaint.color = Color.argb((210 * pulse).toInt(), 255, 23, 61)
                    glowPaint.strokeWidth = 5f
                    val arcRect = RectF(cx - maxR * 0.90f, cy - maxR * 0.90f, cx + maxR * 0.90f, cy + maxR * 0.90f)
                    canvas.drawArc(arcRect, phase * 360f, 180f, false, glowPaint)
                    glowPaint.color = Color.argb(140, 255, 255, 255)
                    glowPaint.strokeWidth = 2.5f
                    canvas.drawArc(arcRect, -phase * 360f + 90f, 95f, false, glowPaint)
                }
                CompanionOrbState.SPEAKING -> {
                    val scaleWave = 0.5f + 0.5f * sin(phase * Math.PI * 4.0).toFloat()
                    glowPaint.color = Color.argb((150 + 90 * scaleWave).toInt(), 255, 23, 61)
                    glowPaint.strokeWidth = 4.5f
                    canvas.drawCircle(cx, cy, coreR + 5f + 4f * scaleWave, glowPaint)
                }
                CompanionOrbState.PAUSED, CompanionOrbState.ERROR -> {
                    glowPaint.color = Color.parseColor("#FFFFB74D")
                    glowPaint.strokeWidth = 4.5f
                    canvas.drawCircle(cx, cy, coreR + 4f, glowPaint)
                }
                CompanionOrbState.IDLE -> {
                    val breathe = 0.45f + 0.45f * sin(phase * Math.PI * 2.0).toFloat()
                    glowPaint.color = Color.argb((100 + 110 * breathe).toInt(), 255, 23, 61)
                    glowPaint.strokeWidth = 3.2f
                    canvas.drawCircle(cx, cy, coreR + 3f, glowPaint)
                }
            }

            // Inner black orb body
            fillPaint.color = Color.parseColor("#FF08090D")
            canvas.drawCircle(cx, cy, coreR, fillPaint)

            // Official logo clipped circularly inside orb
            val bmp = logoBitmap
            if (bmp != null) {
                if (!shaderInitialized) {
                    val shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    logoPaint.shader = shader
                    shaderInitialized = true
                }
                val scale = (coreR * 2f) / min(bmp.width, bmp.height).toFloat()
                shaderMatrix.reset()
                shaderMatrix.setScale(scale, scale)
                shaderMatrix.postTranslate(cx - (bmp.width * scale) / 2f, cy - (bmp.height * scale) / 2f)
                logoPaint.shader?.setLocalMatrix(shaderMatrix)
                canvas.drawCircle(cx, cy, coreR * 0.92f, logoPaint)
            }

            // Neon border ring
            glowPaint.color = if (state == CompanionOrbState.ERROR || state == CompanionOrbState.PAUSED) {
                Color.parseColor("#FFFFB74D")
            } else {
                Color.parseColor("#FFFF173D")
            }
            glowPaint.strokeWidth = 4f
            canvas.drawCircle(cx, cy, coreR, glowPaint)

            // Live audio waveform overlay inside orb
            if (state == CompanionOrbState.SPEAKING || (state == CompanionOrbState.LISTENING && rms > 0.04f)) {
                val barCount = 5
                val barW = 4f
                val gap = 4f
                val startX = cx - ((barCount * barW + (barCount - 1) * gap) / 2f)
                for (i in 0 until barCount) {
                    val wave = abs(sin((phase * Math.PI * 2.0) + i * 0.9)).toFloat()
                    val amp = if (state == CompanionOrbState.SPEAKING) (0.4f + 0.6f * wave) else (0.3f + 0.7f * rms * wave)
                    val h = (16f * amp).coerceIn(4f, 18f)
                    val left = startX + i * (barW + gap)
                    canvas.drawRoundRect(
                        RectF(left, cy + coreR * 0.35f - h / 2f, left + barW, cy + coreR * 0.35f + h / 2f),
                        3f,
                        3f,
                        wavePaint
                    )
                }
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "ghost_overlay_channel"
        private const val NOTIFICATION_ID = 4003
        const val ACTION_START = "com.example.overlay.START"
        const val ACTION_STOP = "com.example.overlay.STOP"
        const val ACTION_RESET_POSITION = "com.example.overlay.RESET_POSITION"
        const val ACTION_TOGGLE_PANEL = "com.example.overlay.TOGGLE_PANEL"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, GhostOverlayService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, GhostOverlayService::class.java).apply { action = ACTION_STOP })
        }

        fun resetPosition(context: Context) {
            context.startService(Intent(context, GhostOverlayService::class.java).apply { action = ACTION_RESET_POSITION })
        }
    }
}
