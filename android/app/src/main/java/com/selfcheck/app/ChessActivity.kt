package com.selfcheck.app

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

private enum class ChessPhase { CALIBRATE, CONFIRM_SETUP, PLAYING, GAME_OVER }

private enum class Strength(val label: String, val depth: Int, val ms: Long) {
    EASY("쉬움", 3, 500), NORMAL("보통", 5, 1200), STRONG("강함", 7, 2500)
}

/**
 * 체스판을 카메라로 비추면 다음 수를 알려주는 화면.
 *
 * 사진만 보고 "이건 나이트" 식으로 기물 모양을 알아내지 않습니다(학습된 모델이 없으면 믿을 수 없어서).
 * 대신: ① 네 모서리를 눌러 보정 → ② 표준 시작 배치인지 확인(그 순간 밝기로 이 보드·조명 기준을 만듦) →
 * ③ 그 다음부터는 "각 칸이 비었는지, 희거나 검은 무언가가 있는지"만 보고, 그 변화가 지금 둘 수 있는
 * 합법 수 중 정확히 하나와 맞으면 그 수가 둬졌다고 판단합니다. 안 맞으면 추측하지 않고 그대로 두며,
 * "수 직접 고르기"로 사용자가 목록(항상 합법 수만)에서 골라 바로잡을 수 있습니다.
 */
class ChessActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var overlay: ChessOverlay
    private lateinit var status: TextView
    private lateinit var moveText: TextView
    private lateinit var strengthBtn: Button
    private val analyzeExec = Executors.newSingleThreadExecutor()
    private val searchExec = Executors.newSingleThreadExecutor()
    private var camera: Camera? = null
    private var torch = false

    @Volatile private var phase = ChessPhase.CALIBRATE
    @Volatile private var calibration: BoardCalibration? = null
    @Volatile private var fit: CalibrationFit.Fit? = null
    @Volatile private var orientationIdx: Int = 0
    @Volatile private var board: Board = Board.startPos()
    @Volatile private var frameSize = Size(1, 1)
    @Volatile private var strength = Strength.NORMAL
    @Volatile private var confirmSetupRequested = false
    @Volatile private var searching = false
    private val history = java.util.Collections.synchronizedList(ArrayList<String>())
    private val corners = ArrayList<Pair<Double, Double>>()
    private var lastObs: Array<SquareObs>? = null
    private var stableCount = 0
    private var lastAppliedAt = 0L

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) startCamera() else status.text = "카메라 권한이 필요해요" }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        previewView = PreviewView(this).apply { implementationMode = PreviewView.ImplementationMode.PERFORMANCE; scaleType = PreviewView.ScaleType.FILL_CENTER }
        root.addView(previewView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        overlay = ChessOverlay(this) { x, y -> onTap(x, y) }
        root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(10), dp(10), dp(6)); gravity = Gravity.CENTER_VERTICAL }
        top.addView(Button(this).apply { text = "‹"; textSize = 20f; UiKit.styleButton(this, BtnStyle.ON_DARK, 18f, 4); setOnClickListener { finish() } }, LinearLayout.LayoutParams(dp(44), dp(44)))
        top.addView(TextView(this).apply { text = "체스 수 추천"; setTextColor(Color.WHITE); textSize = 16f; setTypeface(null, android.graphics.Typeface.BOLD); setPadding(dp(10), 0, 0, 0) })
        root.addView(top, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(10)); setBackgroundColor(Color.argb(180, 0, 0, 0)) }
        status = TextView(this).apply { setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER; setLineSpacing(0f, 1.1f) }
        moveText = TextView(this).apply { setTextColor(Color.rgb(255, 225, 110)); textSize = 18f; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6)); setTypeface(null, android.graphics.Typeface.BOLD) }
        bottom.addView(status); bottom.addView(moveText)
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(t: String, f: (Button) -> Unit) = Button(this).apply { text = t; textSize = 11f; UiKit.styleButton(this, BtnStyle.ON_DARK, 11f, 6); setOnClickListener { f(this) } }
            .also { bar.addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) }) }
        btn("다시 보정") { recalibrate() }
        btn("새 게임") { newGame() }
        btn("수 고르기") { pickMoveManually() }
        strengthBtn = btn("난이도: ${strength.label}") { b -> strength = Strength.entries[(Strength.entries.indexOf(strength) + 1) % Strength.entries.size]; b.text = "난이도: ${strength.label}"; refreshSuggestion() }
        btn("플래시") { b -> torch = !torch; camera?.cameraControl?.enableTorch(torch); b.text = if (torch) "플래시 끔" else "플래시" }
        bottom.addView(bar)
        root.addView(bottom, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() { finish() } })

        updateInstructionText()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera() else askCamera.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val ratio = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
            val preview = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
                .build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).setResolutionStrategy(ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(analyzeExec) { analyze(it) }
            runCatching {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }.onFailure { status.text = "카메라를 열 수 없어요: ${it.message}" }
        }, ContextCompat.getMainExecutor(this))
    }

    // ------------------------------------------------------------------ 화면 흐름
    private fun updateInstructionText() {
        status.text = when (phase) {
            ChessPhase.CALIBRATE -> "체스판(또는 체스판이 보이는 내 다른 기기 화면)의 네 모서리를, 아무 곳에서나 시작해서 시계 방향으로 눌러주세요 (${corners.size}/4)"
            ChessPhase.CONFIRM_SETUP -> "기물을 표준 시작 배치로 놓고(화면이면 그 상태로 띄워 두고), 화면을 한 번 눌러 확인하세요 — 어느 방향으로 찍었는지는 이때 자동으로 알아내요"
            ChessPhase.PLAYING -> "${ChessNotation.sideNameKo(board.sideToMove)} 차례 — 추천한 수를 실제로 두면 자동으로 넘어가요"
            ChessPhase.GAME_OVER -> "게임이 끝났어요 — '새 게임'을 눌러 다시 시작하세요"
        }
    }

    private fun onTap(xView: Float, yView: Float) {
        if (phase == ChessPhase.CALIBRATE) {
            val fw = frameSize.width; val fh = frameSize.height
            if (fw <= 1 || overlay.width <= 0) return
            val m = FillCenter(overlay.width, overlay.height, fw, fh)
            val fx = ((xView - m.ox) / m.s).toDouble(); val fy = ((yView - m.oy) / m.s).toDouble()
            corners += Pair(fx, fy)
            overlay.corners = corners.toList()
            if (corners.size == 4) {
                calibration = BoardCalibration.fromCorners(corners[0], corners[1], corners[2], corners[3])
                overlay.calibration = calibration
                phase = ChessPhase.CONFIRM_SETUP
            }
            updateInstructionText(); overlay.postInvalidate()
        } else if (phase == ChessPhase.CONFIRM_SETUP) {
            confirmSetupRequested = true
        }
    }

    private fun recalibrate() {
        phase = ChessPhase.CALIBRATE; corners.clear(); calibration = null; fit = null; orientationIdx = 0
        overlay.corners = emptyList(); overlay.calibration = null; overlay.suggestFrom = null; overlay.suggestTo = null
        updateInstructionText(); overlay.postInvalidate()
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
        if (mv == null) { moveText.text = ""; overlay.suggestFrom = null; overlay.suggestTo = null; overlay.postInvalidate(); return }
        val san = ChessNotation.san(board, mv)
        val ko = ChessNotation.koreanDescription(board, mv)
        val scoreTxt = r.mateIn?.let { if (it > 0) "외통까지 ${it}수" else "상대가 외통까지 ${-it}수 — 불리해요" } ?: "평가 %+.1f".format(r.scoreCp / 100.0)
        moveText.text = "$ko\n$san · $scoreTxt"
        // 보드 방향이 돌아가 있을 수 있어서(화면에 뜬 체스판이 180도로 보이는 경우 등), 엔진이 말하는
        // "진짜 칸"을 보정이 실제로 가리키는 자리(탭한 순서 기준 자리)로 바꿔서 표시해야 함
        overlay.suggestFrom = nominalSquare(mv.from); overlay.suggestTo = nominalSquare(mv.to); overlay.postInvalidate()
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
        AlertDialog.Builder(this).setTitle("방금 둔 수를 고르세요 (합법 수만 보여줘요)")
            .setItems(sans.toTypedArray()) { _, i -> applyConfirmedMove(legal[i]) }
            .setNegativeButton("취소", null).show()
    }

    private fun askPromotionChoice(obs: Array<SquareObs>) {
        val squares = MoveInference.ambiguousPromotionSquares(board, obs) ?: return
        val options = arrayOf("퀸", "룩", "비숍", "나이트")
        val types = arrayOf(PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT)
        AlertDialog.Builder(this).setTitle("무엇으로 승진했나요?")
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
    }

    // ------------------------------------------------------------------ 카메라 분석
    private fun analyze(img: ImageProxy) {
        try {
            val raw = img.toBitmap()
            val mtx = Matrix().apply { postRotate(img.imageInfo.rotationDegrees.toFloat()) }
            val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, mtx, true)
            if (bmp !== raw) raw.recycle()
            frameSize = Size(bmp.width, bmp.height)
            overlay.frameSize = frameSize

            val cal = calibration
            if (cal == null || phase == ChessPhase.CALIBRATE) { bmp.recycle(); return }

            if (phase == ChessPhase.CONFIRM_SETUP) {
                if (confirmSetupRequested) {
                    confirmSetupRequested = false
                    val rawBright = BoardSampler.sampleBrightness(bmp, cal)
                    // 네 모서리를 어디서부터 시계 방향으로 눌렀든(회전 네 가지) 표준 시작 배치와 가장 잘 맞는
                    // 방향을 자동으로 찾음 — 물리 체스판이든, 화면에 뜬(상대에 따라 돌아가 보이는) 체스판이든.
                    val result = OrientationDetect.detect(rawBright)
                    val mismatches = SetupCheck.check(Array(64) { i -> SquareClassifier.classify(result.remappedBrightness[i], result.fit.emptyBaseline[i], result.fit.midpoint, result.fit.occThreshold) })
                    fit = result.fit; orientationIdx = result.orientationIndex
                    runOnUiThread {
                        phase = ChessPhase.PLAYING
                        status.text = if (mismatches.isEmpty()) "시작 배치를 확인했어요" else "표준 배치와 다르게 보인 칸이 ${mismatches.size}개 있었지만 시작 배치로 보고 진행해요(조명·보정 때문일 수 있어요)"
                        refreshSuggestion()
                    }
                }
                bmp.recycle(); return
            }
            if (phase != ChessPhase.PLAYING) { bmp.recycle(); return }
            val f = fit
            if (f == null) { bmp.recycle(); return }
            val rawBright = BoardSampler.sampleBrightness(bmp, cal)
            bmp.recycle()
            val bright = OrientationDetect.remapByIndex(rawBright, orientationIdx)
            val obs = Array(64) { i -> SquareClassifier.classify(bright[i], f.emptyBaseline[i], f.midpoint, f.occThreshold) }
            processObservation(obs)
        } catch (e: Exception) {
            runOnUiThread { status.text = "인식 중 오류: ${e.message}" }
        } finally {
            img.close()
        }
    }

    private fun observeExpected(b: Board): Array<SquareObs> = Array(64) { i -> val p = b.sq[i]; if (p == null) SquareObs.EMPTY else if (p.side == Side.WHITE) SquareObs.WHITE else SquareObs.BLACK }

    private fun obsCompatible(a: Array<SquareObs>, b: Array<SquareObs>): Boolean {
        for (i in 0 until 64) { if (a[i] == SquareObs.UNKNOWN || b[i] == SquareObs.UNKNOWN) continue; if (a[i] != b[i]) return false }
        return true
    }

    /** 체크를 당하고 있으면 잡는 수만 보면 안 되고(도망칠 다른 수가 더 나을 수 있어서) 모든 수를 봄 — 이 함수는 분석 스레드에서만 호출 */
    private fun processObservation(obs: Array<SquareObs>) {
        val prev = lastObs
        stableCount = if (prev != null && obsCompatible(prev, obs)) stableCount + 1 else 1
        lastObs = obs
        if (stableCount < STABLE_FRAMES) return
        if (obsCompatible(observeExpected(board), obs)) return // 아직 안 바뀜(기물을 든 손이 지나가는 중일 수도 있음)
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
        analyzeExec.shutdown(); searchExec.shutdown()
    }

    companion object { private const val STABLE_FRAMES = 4 }
}

/** 보정 모서리 점, 체스판 격자, 추천 수의 출발·도착 칸을 그립니다. */
class ChessOverlay(ctx: Context, private val onTap: (Float, Float) -> Unit) : View(ctx) {
    @Volatile var calibration: BoardCalibration? = null
    @Volatile var frameSize: Size = Size(1, 1)
    @Volatile var corners: List<Pair<Double, Double>> = emptyList()
    @Volatile var suggestFrom: Int? = null
    @Volatile var suggestTo: Int? = null
    private val d = resources.displayMetrics.density
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = Color.argb(150, 255, 255, 255) }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 210, 60) }
    private val fromPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * d; color = Color.rgb(90, 200, 255) }
    private val toPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * d; color = Color.rgb(90, 255, 140) }

    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.action == MotionEvent.ACTION_DOWN) onTap(e.x, e.y); return true }

    override fun onDraw(c: Canvas) {
        val fw = frameSize.width; val fh = frameSize.height
        if (fw <= 1) return
        val m = FillCenter(width, height, fw, fh)
        fun pt(p: Pair<Double, Double>) = Pair(m.x(p.first.toFloat()), m.y(p.second.toFloat()))

        for (p in corners) { val (x, y) = pt(p); c.drawCircle(x, y, 9 * d, dotPaint) }

        val cal = calibration ?: return
        for (i in 0 until 64) {
            val cs = cal.squareCorners(fileOf(i), rankOf(i)).map { pt(it) }
            val path = Path().apply { moveTo(cs[0].first, cs[0].second); for (k in 1..3) lineTo(cs[k].first, cs[k].second); close() }
            c.drawPath(path, gridPaint)
        }
        val from = suggestFrom; val to = suggestTo
        if (from != null && to != null) {
            val fc = pt(cal.squareCenter(fileOf(from), rankOf(from))); val tc = pt(cal.squareCenter(fileOf(to), rankOf(to)))
            c.drawLine(fc.first, fc.second, tc.first, tc.second, toPaint)
            c.drawCircle(fc.first, fc.second, 22 * d, fromPaint); c.drawCircle(tc.first, tc.second, 22 * d, toPaint)
        }
    }
}
