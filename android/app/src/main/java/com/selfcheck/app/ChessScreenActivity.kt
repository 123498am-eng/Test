package com.selfcheck.app

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * 카메라 대신 "내 화면"을 캡처해서 체스판을 인식하는 화면 — 휴대폰이 한 대뿐일 때, 분할 화면으로
 * 체스 앱을 한쪽에 띄워 놓고 이 화면으로 읽는 용도.
 *
 * 체스 규칙·엔진·보정·칸 분류·방향 자동 감지·수 추론은 [ChessActivity](카메라 모드)와 완전히
 * 같은 코드([ChessFrame] 등 공유 로직)를 쓰고, 여기서 다른 건 사진을 "카메라로 찍기" 대신
 * "화면을 그대로 캡처하기"([ChessCaptureService], 안드로이드 MediaProjection API)로 얻는다는 점뿐입니다.
 *
 * 화면 캡처는 안드로이드 정책상 사용자가 직접 허락 창에서 "시작"을 눌러야 하고, 켜져 있는 동안
 * 상태 표시줄에 "화면을 캡처 중" 알림이 계속 떠요(안드로이드가 모든 앱에 강제하는 것이라 끌 수 없음).
 */
class ChessScreenActivity : ComponentActivity() {
    private lateinit var overlay: ChessOverlay
    private lateinit var status: TextView
    private lateinit var moveText: TextView
    private lateinit var strengthBtn: Button
    private lateinit var captureBtn: Button
    private lateinit var overlayBtn: Button
    private val captureExec = Executors.newSingleThreadExecutor()
    private val searchExec = Executors.newSingleThreadExecutor()

    @Volatile private var phase = ChessPhase.CALIBRATE
    @Volatile private var calibration: BoardCalibration? = null
    @Volatile private var fit: CalibrationFit.Fit? = null
    @Volatile private var orientationIdx: Int = 0
    @Volatile private var board: Board = Board.startPos()
    @Volatile private var frameSize = Size(1, 1)
    @Volatile private var strength = Strength.NORMAL
    @Volatile private var confirmSetupRequested = false
    @Volatile private var searching = false
    @Volatile private var capturing = false
    @Volatile private var overlayShown = false
    @Volatile private var usingCalibOverlay = false
    private var pendingOverlayCalibration = false
    private var calibWindowManager: WindowManager? = null
    private var calibOverlayView: View? = null
    private var calibOverlayCanvas: ChessOverlay? = null
    private var calibStatusText: TextView? = null
    private val history = java.util.Collections.synchronizedList(ArrayList<String>())
    private val corners = ArrayList<Pair<Double, Double>>()
    private var lastObs: Array<SquareObs>? = null
    private var stableCount = 0
    private var lastAppliedAt = 0L

    private var captureService: ChessCaptureService? = null
    private var boundToService = false
    private var pendingProjection: Pair<Int, Intent>? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = (binder as? ChessCaptureService.LocalBinder)?.service ?: return
            captureService = svc
            boundToService = true
            svc.onFrame = { bmp -> onScreenFrame(bmp) }
            svc.onProjectionStopped = { runOnUiThread { if (capturing) stopScreenCapture(systemInitiated = true) } }
            pendingProjection?.let { (code, data) -> svc.start(code, data) }
            pendingProjection = null
        }
        override fun onServiceDisconnected(name: ComponentName?) { captureService = null; boundToService = false }
    }

    private val askProjection = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            pendingProjection = Pair(result.resultCode, data)
            ContextCompat.startForegroundService(this, Intent(this, ChessCaptureService::class.java))
            bindService(Intent(this, ChessCaptureService::class.java), connection, Context.BIND_AUTO_CREATE)
            capturing = true
            captureBtn.text = "화면 보기 끄기"
            updateInstructionText()
            offerOverlayCalibration()
        } else {
            status.text = "화면 캡처를 허락해야 이 모드를 쓸 수 있어요"
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        if (pendingOverlayCalibration && Settings.canDrawOverlays(this) && capturing && !usingCalibOverlay &&
            (phase == ChessPhase.CALIBRATE || phase == ChessPhase.CONFIRM_SETUP)
        ) {
            pendingOverlayCalibration = false
            startCalibOverlay()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        overlay = ChessOverlay(this) { x, y -> onTap(x, y) }
        root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(10), dp(10), dp(6)); gravity = Gravity.CENTER_VERTICAL }
        top.addView(Button(this).apply { text = "‹"; textSize = 20f; UiKit.styleButton(this, BtnStyle.ON_DARK, 18f, 4); setOnClickListener { finish() } }, LinearLayout.LayoutParams(dp(44), dp(44)))
        top.addView(TextView(this).apply { text = "체스 수 추천 — 내 화면 보기"; setTextColor(Color.WHITE); textSize = 16f; setTypeface(null, android.graphics.Typeface.BOLD); setPadding(dp(10), 0, 0, 0) })
        root.addView(top, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(10)); setBackgroundColor(Color.argb(180, 0, 0, 0)) }
        status = TextView(this).apply { setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER; setLineSpacing(0f, 1.1f) }
        moveText = TextView(this).apply { setTextColor(Color.rgb(255, 225, 110)); textSize = 18f; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6)); setTypeface(null, android.graphics.Typeface.BOLD) }
        bottom.addView(status); bottom.addView(moveText)
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bar2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, 0) }
        fun btn(row: LinearLayout, t: String, f: (Button) -> Unit) = Button(this).apply { text = t; textSize = 11f; UiKit.styleButton(this, BtnStyle.ON_DARK, 11f, 6); setOnClickListener { f(this) } }
            .also { row.addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) }) }
        captureBtn = btn(bar, "화면 보기 시작") { if (capturing) stopScreenCapture() else startScreenCapture() }
        btn(bar, "다시 보정") { recalibrate() }
        btn(bar, "새 게임") { newGame() }
        overlayBtn = btn(bar2, "다른 화면 위에 표시") { toggleOverlay() }
        btn(bar2, "수 고르기") { pickMoveManually() }
        strengthBtn = btn(bar2, "난이도: ${strength.label}") { b -> strength = Strength.entries[(Strength.entries.indexOf(strength) + 1) % Strength.entries.size]; b.text = "난이도: ${strength.label}"; refreshSuggestion() }
        bottom.addView(bar); bottom.addView(bar2)
        root.addView(bottom, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() { finish() } })

        updateInstructionText()
    }

    private fun startScreenCapture() {
        val mgr = getSystemService(MediaProjectionManager::class.java)
        // 안드로이드 14부터는 허락 창에 "전체 화면" 대신 "앱 하나만 공유"를 고를 수 있게 돼 있는데,
        // "앱 하나만"을 고르면 그 앱에서 벗어나는(=분할 화면으로 체스 앱을 보는) 순간 안드로이드가
        // 자동으로 캡처를 멈춰 버립니다(기기 설계상 그런 것). 그래서 애초에 "전체 화면"만 허락하도록
        // 강제해서, 사용자가 잘못 고를 일이 없게 합니다.
        val intent = if (Build.VERSION.SDK_INT >= 34) mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else mgr.createScreenCaptureIntent()
        status.text = "화면 캡처를 허락하는 창이 뜰 거예요 — 허락하면 지금부터 화면 전체가 캡처돼요"
        askProjection.launch(intent)
    }

    /** systemInitiated=true: 끄기 버튼이 아니라 안드로이드/기기 쪽에서 캡처가 먼저 끝났을 때 */
    private fun stopScreenCapture(systemInitiated: Boolean = false) {
        stopCalibOverlay()
        captureService?.stopCapture()
        if (boundToService) { runCatching { unbindService(connection) }; boundToService = false }
        captureService = null
        capturing = false
        overlayShown = false
        captureBtn.text = "화면 보기 시작"
        overlayBtn.text = "다른 화면 위에 표시"
        overlay.previewBitmap = null; overlay.postInvalidate()
        if (systemInitiated) {
            status.text = "화면 캡처가 멈췄어요. 흔한 원인: ① (안드로이드 13 이하에서) 허락 창에서 '화면 하나만 공유'를 선택했는데 다른 화면으로 넘어갔거나 ② 기기의 배터리 절전 기능이 이 앱을 백그라운드에서 꺼버렸을 수 있어요.\n'화면 보기 시작'을 다시 눌러 보세요. 그래도 계속 멈추면 설정 → 배터리에서 이 앱의 배터리 사용을 '제한 없음'으로 바꿔 보세요."
        } else {
            updateInstructionText()
        }
    }

    /** 체스 앱을 전체 화면으로 보면서도 추천 수를 보려면 쓰는, 다른 앱 위에 떠 있는 작은 창 */
    private fun toggleOverlay() {
        if (overlayShown) {
            captureService?.hideOverlay()
            overlayShown = false
            overlayBtn.text = "다른 화면 위에 표시"
            return
        }
        if (!capturing) { status.text = "먼저 '화면 보기 시작'을 눌러 화면 캡처를 켜 주세요"; return }
        if (!Settings.canDrawOverlays(this)) {
            android.app.AlertDialog.Builder(this)
                .setTitle("다른 화면 위에 표시 권한 필요")
                .setMessage("체스 앱을 전체 화면으로 보면서도 추천 수를 보려면, 안드로이드의 '다른 앱 위에 표시' 권한이 필요해요. 설정 화면에서 이 앱을 켜 주신 뒤, 다시 이 버튼을 눌러 주세요.")
                .setPositiveButton("설정 열기") { _, _ -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
                .setNegativeButton("취소", null)
                .show()
            return
        }
        captureService?.showOverlay()
        captureService?.updateOverlay(moveText.text.toString().ifBlank { "다음 수를 계산하고 있어요…" })
        overlayShown = true
        overlayBtn.text = "오버레이 끄기"
        status.text = "화면 구석에 작은 추천 수 창이 떴어요. 보드를 가리면 끌어서 옮기고, 눌러서 이 앱을 다시 열 수 있어요.\n이제 체스 앱으로 전체 화면 전환해도 괜찮아요(뒤로가기나 최근 앱에서 체스 앱으로 전환)."
    }

    /**
     * 분할 화면 없이, 체스 앱을 전체 화면으로 둔 채로 바로 보정할 수 있도록 — 화면 캡처가 시작되자마자
     * 바로 제안합니다. "다른 앱 위에 표시" 권한이 있으면 투명한 보정용 창을 띄우고, 없으면 설정으로
     * 안내하되, 거절해도 예전처럼 분할 화면으로 계속 쓸 수 있습니다(이 제안은 선택 사항).
     */
    private fun offerOverlayCalibration() {
        if (usingCalibOverlay || phase == ChessPhase.PLAYING || phase == ChessPhase.GAME_OVER) return
        if (!Settings.canDrawOverlays(this)) {
            android.app.AlertDialog.Builder(this)
                .setTitle("분할 화면 없이 바로 보정하기")
                .setMessage("체스 앱을 전체 화면으로 둔 채로도 보정할 수 있도록, '다른 앱 위에 표시' 권한을 한 번 켜 주세요. 켜지 않아도 지금처럼 분할 화면으로 계속 쓸 수 있어요.")
                .setPositiveButton("설정 열기") { _, _ -> pendingOverlayCalibration = true; startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
                .setNegativeButton("분할 화면으로 계속", null)
                .show()
            return
        }
        startCalibOverlay()
    }

    /** 지금 보정 탭을 실제로 받고 있는 그림판 — 투명 보정 창이 떠 있으면 그쪽, 아니면 이 앱 자체 화면 */
    private fun activeOverlay(): ChessOverlay = calibOverlayCanvas ?: overlay

    private fun startCalibOverlay() {
        if (usingCalibOverlay) return
        val wm = getSystemService(WindowManager::class.java)
        val host = FrameLayout(this)
        val calOverlay = ChessOverlay(this) { x, y -> onTap(x, y) }
        calOverlay.frameSize = frameSize
        host.addView(calOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.argb(190, 0, 0, 0)); setPadding(dp(10), dp(8), dp(10), dp(8)) }
        val instr = TextView(this).apply { setTextColor(Color.WHITE); textSize = 12f; setPadding(0, 0, dp(8), 0) }
        bar.addView(instr, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bar.addView(Button(this).apply { text = "다시 보정"; textSize = 10f; UiKit.styleButton(this, BtnStyle.ON_DARK, 10f, 4); setOnClickListener { recalibrate() } })
        bar.addView(Button(this).apply { text = "분할 화면으로"; textSize = 10f; UiKit.styleButton(this, BtnStyle.ON_DARK, 10f, 4); setOnClickListener { exitCalibOverlayToActivity() } })
        host.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        val added = runCatching { wm.addView(host, params) }.isSuccess
        if (!added) { status.text = "오버레이를 띄우지 못했어요 — 분할 화면으로 계속할게요"; return }

        calibWindowManager = wm
        calibOverlayView = host
        calibOverlayCanvas = calOverlay
        calibStatusText = instr
        usingCalibOverlay = true
        updateCalibOverlayText()
        moveTaskToBack(true)
    }

    private fun stopCalibOverlay() {
        calibOverlayView?.let { v -> runCatching { calibWindowManager?.removeView(v) } }
        calibOverlayView = null; calibOverlayCanvas = null; calibStatusText = null; calibWindowManager = null
        usingCalibOverlay = false
    }

    private fun updateCalibOverlayText() {
        calibStatusText?.text = when (phase) {
            ChessPhase.CALIBRATE -> "체스판의 네 모서리를, 아무 곳에서나 시작해서 시계 방향으로 눌러주세요 (${corners.size}/4)"
            ChessPhase.CONFIRM_SETUP -> "기물을 표준 시작 배치로 두고, 화면을 한 번 눌러 확인하세요"
            else -> ""
        }
    }

    private fun exitCalibOverlayToActivity() {
        stopCalibOverlay()
        startActivity(Intent(this, ChessScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    /** 보정용 투명 창을 쓰던 중이었다면, 끝나자마자 (분할 화면용 화면을 보여주지 않고) 바로 작은 추천 수 창으로 넘어감 */
    private fun enterPlayingFromCalibOverlay() {
        stopCalibOverlay()
        captureService?.showOverlay()
        captureService?.updateOverlay("다음 수를 계산하고 있어요…")
        overlayShown = true
        overlayBtn.text = "오버레이 끄기"
    }

    // ------------------------------------------------------------------ 화면 흐름 (ChessActivity와 동일한 로직)
    private fun updateInstructionText() {
        if (!capturing) { status.text = "먼저 위에 있는 '화면 보기 시작'을 눌러 화면 캡처를 허락해 주세요.\n분할 화면으로 체스판이 보이는 앱을 같이 띄워 두세요."; return }
        status.text = when (phase) {
            ChessPhase.CALIBRATE -> "화면에 보이는 체스판의 네 모서리를, 아무 곳에서나 시작해서 시계 방향으로 눌러주세요 (${corners.size}/4)"
            ChessPhase.CONFIRM_SETUP -> "기물을 표준 시작 배치로 띄워 두고, 화면을 한 번 눌러 확인하세요 — 어느 방향으로 보이는지는 이때 자동으로 알아내요"
            ChessPhase.PLAYING -> "${ChessNotation.sideNameKo(board.sideToMove)} 차례 — 추천한 수를 실제로 두면 자동으로 넘어가요"
            ChessPhase.GAME_OVER -> "게임이 끝났어요 — '새 게임'을 눌러 다시 시작하세요"
        }
    }

    private fun onTap(xView: Float, yView: Float) {
        if (!capturing) return
        val ov = activeOverlay()
        if (phase == ChessPhase.CALIBRATE) {
            val fw = frameSize.width; val fh = frameSize.height
            if (fw <= 1 || ov.width <= 0) return
            val m = FillCenter(ov.width, ov.height, fw, fh)
            val fx = ((xView - m.ox) / m.s).toDouble(); val fy = ((yView - m.oy) / m.s).toDouble()
            corners += Pair(fx, fy)
            ov.corners = corners.toList()
            if (corners.size == 4) {
                calibration = BoardCalibration.fromCorners(corners[0], corners[1], corners[2], corners[3])
                ov.calibration = calibration
                phase = ChessPhase.CONFIRM_SETUP
            }
            updateInstructionText(); updateCalibOverlayText(); ov.postInvalidate()
        } else if (phase == ChessPhase.CONFIRM_SETUP) {
            confirmSetupRequested = true
        }
    }

    private fun recalibrate() {
        phase = ChessPhase.CALIBRATE; corners.clear(); calibration = null; fit = null; orientationIdx = 0
        val ov = activeOverlay()
        ov.corners = emptyList(); ov.calibration = null; ov.suggestFrom = null; ov.suggestTo = null
        updateInstructionText(); updateCalibOverlayText(); ov.postInvalidate()
    }

    private fun newGame() {
        board = Board.startPos(); history.clear(); lastObs = null; stableCount = 0
        phase = if (calibration != null) ChessPhase.CONFIRM_SETUP else ChessPhase.CALIBRATE
        moveText.text = ""; overlay.suggestFrom = null; overlay.suggestTo = null; overlay.postInvalidate()
        updateInstructionText()
    }

    private fun refreshSuggestion() {
        if (phase != ChessPhase.PLAYING || searching) return
        searching = true
        val b = board; val s = strength
        searchExec.execute {
            val r = ChessEngine.bestMove(b, s.depth, s.ms)
            runOnUiThread { searching = false; if (phase == ChessPhase.PLAYING && board === b) showSuggestion(r) }
        }
    }

    private fun showSuggestion(r: ChessEngine.SearchResult) {
        val mv = r.move
        if (mv == null) { moveText.text = ""; overlay.suggestFrom = null; overlay.suggestTo = null; overlay.postInvalidate(); if (overlayShown) captureService?.updateOverlay("둘 수 있는 수가 없어요"); return }
        val san = ChessNotation.san(board, mv)
        val ko = ChessNotation.koreanDescription(board, mv)
        val scoreTxt = r.mateIn?.let { if (it > 0) "외통까지 ${it}수" else "상대가 외통까지 ${-it}수 — 불리해요" } ?: "평가 %+.1f".format(r.scoreCp / 100.0)
        moveText.text = "$ko\n$san · $scoreTxt"
        overlay.suggestFrom = nominalSquare(mv.from); overlay.suggestTo = nominalSquare(mv.to); overlay.postInvalidate()
        if (overlayShown) captureService?.updateOverlay("$ko\n$san · $scoreTxt")
    }

    /** 체스 규칙상의 "진짜" 칸 → 네 모서리를 탭한 순서 기준으로 그 칸이 실제로 있는 자리 (오버레이 그리기용) */
    private fun nominalSquare(trueSq: Int): Int {
        val (nf, nr) = OrientationDetect.ROTATIONS[orientationIdx](fileOf(trueSq), rankOf(trueSq))
        return squareOf(nf, nr)
    }

    private fun pickMoveManually() {
        if (phase == ChessPhase.CALIBRATE || phase == ChessPhase.GAME_OVER) return
        val legal = MoveGen.legalMoves(board)
        if (legal.isEmpty()) return
        val sans = legal.map { ChessNotation.san(board, it, legal) }
        android.app.AlertDialog.Builder(this).setTitle("방금 둔 수를 고르세요 (합법 수만 보여줘요)")
            .setItems(sans.toTypedArray()) { _, i -> applyConfirmedMove(legal[i]) }
            .setNegativeButton("취소", null).show()
    }

    private fun askPromotionChoice(obs: Array<SquareObs>) {
        val squares = MoveInference.ambiguousPromotionSquares(board, obs) ?: return
        val options = arrayOf("퀸", "룩", "비숍", "나이트")
        val types = arrayOf(PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT)
        android.app.AlertDialog.Builder(this).setTitle("무엇으로 승진했나요?")
            .setItems(options) { _, i -> applyConfirmedMove(Move(squares.first, squares.second, types[i])) }
            .setCancelable(false).show()
    }

    private fun applyConfirmedMove(move: Move) {
        val prevKey = board.positionKey()
        val next = board.clone(); next.applyMove(move)
        history.add(prevKey)
        board = next
        lastObs = null; stableCount = 0; lastAppliedAt = System.currentTimeMillis()
        val st = gameStatus(board, history)
        if (st == GameStatus.ONGOING) { phase = ChessPhase.PLAYING; updateInstructionText(); refreshSuggestion() } else { phase = ChessPhase.GAME_OVER; showGameOver(st) }
    }

    private fun showGameOver(st: GameStatus) {
        updateInstructionText()
        moveText.text = when (st) {
            GameStatus.CHECKMATE -> "체크메이트! ${ChessNotation.sideNameKo(board.sideToMove.opposite())} 승리"
            GameStatus.STALEMATE -> "스테일메이트 — 무승부"
            GameStatus.DRAW_INSUFFICIENT_MATERIAL -> "남은 기물로는 외통을 낼 수 없어요 — 무승부"
            GameStatus.DRAW_50_MOVE -> "50수 규칙으로 무승부"
            GameStatus.DRAW_REPETITION -> "같은 위치가 세 번 나와서 무승부"
            GameStatus.ONGOING -> ""
        }
        overlay.suggestFrom = null; overlay.suggestTo = null; overlay.postInvalidate()
        if (overlayShown) captureService?.updateOverlay(moveText.text.toString())
    }

    // ------------------------------------------------------------------ 화면 캡처 프레임 처리
    /** [ChessCaptureService] 가 화면을 한 장 캡처할 때마다 메인 스레드에서 불림 */
    private fun onScreenFrame(bmp: Bitmap) {
        frameSize = Size(bmp.width, bmp.height)
        overlay.frameSize = frameSize
        calibOverlayCanvas?.let { it.frameSize = frameSize }
        // 보정용 투명 창이 떠 있을 때는 실제 화면이 바로 비쳐 보이니, 캡처한 사진을 따로 그릴 필요가 없음
        if (!usingCalibOverlay) { overlay.previewBitmap = bmp; overlay.postInvalidate() }
        captureExec.execute { analyze(bmp) }
    }

    private fun analyze(bmp: Bitmap) {
        try {
            val cal = calibration
            if (cal == null || phase == ChessPhase.CALIBRATE) return

            if (phase == ChessPhase.CONFIRM_SETUP) {
                if (confirmSetupRequested) {
                    confirmSetupRequested = false
                    val result = ChessFrame.confirmSetup(bmp, cal)
                    fit = result.fit; orientationIdx = result.orientationIndex
                    runOnUiThread {
                        phase = ChessPhase.PLAYING
                        status.text = if (result.mismatches == 0) "시작 배치를 확인했어요" else "표준 배치와 다르게 보인 칸이 ${result.mismatches}개 있었지만 시작 배치로 보고 진행해요(화질·보정 때문일 수 있어요)"
                        if (usingCalibOverlay) enterPlayingFromCalibOverlay()
                        refreshSuggestion()
                    }
                }
                return
            }
            if (phase != ChessPhase.PLAYING) return
            val f = fit ?: return
            val obs = ChessFrame.observe(bmp, cal, f, orientationIdx)
            processObservation(obs)
        } catch (e: Exception) {
            runOnUiThread { status.text = "인식 중 오류: ${e.message}" }
        }
    }

    private fun observeExpected(b: Board): Array<SquareObs> = Array(64) { i -> val p = b.sq[i]; if (p == null) SquareObs.EMPTY else if (p.side == Side.WHITE) SquareObs.WHITE else SquareObs.BLACK }

    private fun obsCompatible(a: Array<SquareObs>, b: Array<SquareObs>): Boolean {
        for (i in 0 until 64) { if (a[i] == SquareObs.UNKNOWN || b[i] == SquareObs.UNKNOWN) continue; if (a[i] != b[i]) return false }
        return true
    }

    private fun processObservation(obs: Array<SquareObs>) {
        val prev = lastObs
        stableCount = if (prev != null && obsCompatible(prev, obs)) stableCount + 1 else 1
        lastObs = obs
        if (stableCount < STABLE_FRAMES) return
        if (obsCompatible(observeExpected(board), obs)) return
        val now = System.currentTimeMillis()
        if (now - lastAppliedAt < 700) return
        val b = board
        val move = MoveInference.infer(b, obs)
        if (move == null) {
            if (MoveInference.isAmbiguousPromotion(b, obs)) runOnUiThread { if (board === b) askPromotionChoice(obs) }
            return
        }
        lastAppliedAt = now
        runOnUiThread { if (board === b) applyConfirmedMove(move) }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (capturing) stopScreenCapture()
        captureExec.shutdown(); searchExec.shutdown()
    }

    companion object { private const val STABLE_FRAMES = 4 }
}
