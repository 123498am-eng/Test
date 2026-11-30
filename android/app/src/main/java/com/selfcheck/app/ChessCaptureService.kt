package com.selfcheck.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * 폰 화면을 그대로 읽는 서비스 (안드로이드 "화면 캡처" 권한 필요 — MediaProjection).
 * 카메라 대신 쓰는 용도: 분할 화면으로 체스 앱을 한쪽에, SelfCheck 를 다른 쪽에 띄워 놓으면,
 * 이 서비스가 **화면 전체**를 캡처한 사진을 계속 뽑아 주고, [ChessScreenActivity] 가 그중
 * 사용자가 보정한(모서리를 누른) 부분만 체스판으로 읽습니다.
 *
 * 켜져 있는 동안 안드로이드가 상태 표시줄에 "화면을 캡처 중" 알림을 계속 띄웁니다(꺼서 끌 수 있음) —
 * 화면 캡처 권한을 쓰는 모든 안드로이드 앱이 그렇습니다. 이 알림이 보이는 동안만 캡처합니다.
 */
class ChessCaptureService : Service() {
    companion object {
        private const val CHANNEL = "chess_capture"
        private const val NOTI_ID = 42
    }

    inner class LocalBinder : Binder() { val service: ChessCaptureService get() = this@ChessCaptureService }
    private val binder = LocalBinder()
    override fun onBind(intent: Intent?): IBinder = binder

    /** 화면을 한 장 읽을 때마다 불림 (화면 전체 크기의 비트맵) */
    var onFrame: ((Bitmap) -> Unit)? = null

    /** 캡처가 (끄기 버튼이 아니라) 시스템 쪽에서 먼저 끝났을 때 불림 — 예: 상태 표시줄 알림에서 "중지"를 눌렀을 때 */
    var onProjectionStopped: (() -> Unit)? = null

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var overlayText: TextView? = null

    // 최신 안드로이드는 createVirtualDisplay 전에 콜백을 등록해 두지 않으면 바로 예외를 던짐
    // (화면 캡처가 중간에 끝났을 때 — 예: 사용자가 시스템 알림에서 "중지"를 누를 때 — 자원을 정리하라는 뜻)
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            runCatching { virtualDisplay?.release() }; virtualDisplay = null
            runCatching { imageReader?.close() }; imageReader = null
            projection = null
            onFrame = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            onProjectionStopped?.invoke()
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "체스 — 내 화면 보기", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, ChessScreenActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("체스 수 추천 — 내 화면 분석 중")
            .setContentText("화면에 뜬 체스판을 읽고 있어요. 끄려면 앱에서 '화면 보기 끄기'를 누르세요.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    /** resultCode·data: ActivityResultContracts.StartActivityForResult 로 받은 화면 캡처 허락 결과 그대로 */
    fun start(resultCode: Int, data: Intent) {
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTI_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(NOTI_ID, notification())

        val mgr = getSystemService(MediaProjectionManager::class.java)
        val proj = mgr.getMediaProjection(resultCode, data) ?: return
        projection = proj
        proj.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.coerceAtLeast(1)
        val h = metrics.heightPixels.coerceAtLeast(1)
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val plane = img.planes[0]
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPaddingPx = (rowStride - pixelStride * w) / pixelStride
                val raw = Bitmap.createBitmap(w + rowPaddingPx, h, Bitmap.Config.ARGB_8888)
                raw.copyPixelsFromBuffer(plane.buffer)
                val bmp = if (rowPaddingPx == 0) raw else Bitmap.createBitmap(raw, 0, 0, w, h).also { raw.recycle() }
                onFrame?.invoke(bmp)
            } catch (_: Exception) {
                // 화면 회전·크기 변경 중 한두 프레임이 깨져 나올 수 있음 — 다음 프레임에서 복구되므로 무시
            } finally {
                img.close()
            }
        }, Handler(Looper.getMainLooper()))

        virtualDisplay = proj.createVirtualDisplay(
            "selfcheck_chess_capture", w, h, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, null,
        )
    }

    fun stopCapture() {
        hideOverlay()
        runCatching { virtualDisplay?.release() }; virtualDisplay = null
        runCatching { imageReader?.close() }; imageReader = null
        runCatching { projection?.unregisterCallback(projectionCallback) }
        runCatching { projection?.stop() }; projection = null
        onFrame = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ------------------------------------------------------------------ 다른 앱 위에 떠 있는 작은 추천 수 창
    /**
     * 체스 앱을 전체 화면으로 볼 때도 추천 수를 보려면, 안드로이드의 "다른 앱 위에 표시" 권한으로
     * 화면 맨 위에 작게 떠 있는 창을 띄웁니다(분할 화면을 계속 쓰지 않아도 됨). 캡처된 화면에
     * 이 창도 같이 찍히므로, 보드를 가리지 않는 구석으로 끌어서 옮길 수 있게 했습니다.
     */
    fun showOverlay() {
        if (overlayView != null || !Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WindowManager::class.java)
        windowManager = wm
        val d = resources.displayMetrics.density

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = (16 * d).toInt(); y = (120 * d).toInt() }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
            background = GradientDrawable().apply { setColor(Color.argb(235, 18, 18, 22)); cornerRadius = 10 * d; setStroke((1 * d).toInt(), Color.argb(120, 255, 210, 60)) }
        }
        card.addView(TextView(this).apply { text = "⠿ 체스 수 추천 (끌어서 옮기기 · 눌러서 열기)"; setTextColor(Color.rgb(170, 170, 178)); textSize = 9f })
        val text = TextView(this).apply { setTextColor(Color.rgb(255, 225, 110)); textSize = 13f; setPadding(0, (3 * d).toInt(), 0, 0) }
        overlayText = text
        card.addView(text)

        val openApp = PendingIntent.getActivity(
            this, 1, Intent(this, ChessScreenActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        card.setOnTouchListener(object : View.OnTouchListener {
            var startRawX = 0f; var startRawY = 0f; var startX = 0; var startY = 0; var moved = false
            override fun onTouch(v: View, ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { startRawX = ev.rawX; startRawY = ev.rawY; startX = params.x; startY = params.y; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (ev.rawX - startRawX).toInt(); val dy = (ev.rawY - startRawY).toInt()
                        if (abs(dx) > 8 || abs(dy) > 8) moved = true
                        params.x = startX + dx; params.y = startY + dy
                        runCatching { windowManager?.updateViewLayout(card, params) }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) runCatching { openApp.send() }
                }
                return true
            }
        })

        runCatching { wm.addView(card, params) }.onFailure { return }
        overlayView = card
    }

    /** 추천 수가 새로 나올 때마다 호출 — 오버레이가 꺼져 있으면 그냥 무시됨 */
    fun updateOverlay(text: String) { overlayText?.text = text }

    fun hideOverlay() {
        overlayView?.let { v -> runCatching { windowManager?.removeView(v) } }
        overlayView = null; overlayText = null; windowManager = null
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }
}
