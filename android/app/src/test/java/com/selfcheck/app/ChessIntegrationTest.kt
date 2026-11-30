package com.selfcheck.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 실제 픽셀을 그려서 읽어야 하는 시험은 Robolectric 네이티브 그래픽(미리 받아 둔 안드로이드 SDK 파일)이
 * 있어야 해요. 그 파일이 없으면(이 샌드박스 기본 상태 포함 — 받아 올 인터넷 접속이 안 됨) Robolectric 이
 * 내려받으려다 실패하기 **전에** 통째로 건너뜁니다. `-ProbolectricDir=<받아 둔 폴더>` 를 줬을 때만 실행돼요
 * (UiShotTest 의 ShotRunner 와 같은 방식, 다만 -PuiShots 없이 이 폴더만 있으면 됨).
 */
class NativeGraphicsRunner(cls: Class<*>) : RobolectricTestRunner(cls) {
    override fun isIgnored(child: org.junit.runners.model.FrameworkMethod): Boolean = System.getProperty("robolectric.dependency.dir") == null || super.isIgnored(child)
}

/**
 * 카메라 한 장 → 칸마다 밝기 → 비었는지/색 → 둔 수 추론까지, 전체 사슬을 한 번에 시험합니다.
 * 진짜 카메라는 못 써서(이 샌드박스에 카메라·체스판이 없음) **합성 사진**을 그려서 씁니다:
 * 또렷한(perspective 없는) 체스판을 그린 뒤 Matrix.setPolyToPoly 로 사각형을 비스듬하게 눌러
 * "카메라로 비스듬히 찍은 사진"처럼 만들고, 그 사진의 네 모서리 좌표만 가지고
 * (실제 화면에서 사용자가 탭하는 것과 똑같이) 보정부터 다시 합니다.
 * 이 시험이 확인 못 하는 것: 실제 카메라의 초점·노출·그림자·반사, 진짜 체스 기물의 생김새.
 */
@RunWith(NativeGraphicsRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ChessIntegrationTest {
    private val squarePx = 100
    private val boardPx = squarePx * 8
    private val lightGray = 215; private val darkGray = 95
    private val whitePiece = 245; private val blackPiece = 15

    /** board 상태를 "위에서 똑바로 내려다본" 또렷한 사진으로 그림 (a1=왼쪽 아래) */
    private fun drawCanonical(board: Board): Bitmap {
        val bmp = Bitmap.createBitmap(boardPx, boardPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint()
        for (file in 0 until 8) for (rank in 0 until 8) {
            val light = CalibrationFit.isLightSquare(squareOf(file, rank))
            paint.color = android.graphics.Color.rgb(if (light) lightGray else darkGray, if (light) lightGray else darkGray, if (light) lightGray else darkGray)
            val left = file * squarePx; val top = (7 - rank) * squarePx // 이미지 y 는 아래로 갈수록 커지므로 랭크가 클수록 위쪽(작은 top)
            c.drawRect(left.toFloat(), top.toFloat(), (left + squarePx).toFloat(), (top + squarePx).toFloat(), paint)
            val p = board.sq[squareOf(file, rank)]
            if (p != null) {
                val v = if (p.side == Side.WHITE) whitePiece else blackPiece
                paint.color = android.graphics.Color.rgb(v, v, v)
                c.drawCircle(left + squarePx / 2f, top + squarePx / 2f, squarePx * 0.32f, paint)
            }
        }
        return bmp
    }

    /** 또렷한 사진을 네 모서리가 비스듬한 사각형이 되도록 눌러서(원근 있는 척) 더 큰 캔버스에 그림 */
    private fun warp(canonical: Bitmap, dstCorners: FloatArray): Bitmap {
        val canvasSize = 1000
        val out = Bitmap.createBitmap(canvasSize, canvasSize, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(android.graphics.Color.rgb(40, 40, 40)) // 배경(탁자 등)
        val src = floatArrayOf(0f, canonical.height.toFloat(), canonical.width.toFloat(), canonical.height.toFloat(), canonical.width.toFloat(), 0f, 0f, 0f) // a1,h1,h8,a8 순서(왼아래→시계방향)
        val m = Matrix().apply { setPolyToPoly(src, 0, dstCorners, 0, 4) }
        c.drawBitmap(canonical, m, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun toObs(bright: DoubleArray, fit: CalibrationFit.Fit): Array<SquareObs> = Array(64) { i -> SquareClassifier.classify(bright[i], fit.emptyBaseline[i], fit.midpoint, fit.occThreshold) }

    @Test fun recognizesStandardSetupFromAWarpedSyntheticPhoto() {
        val board = Board.startPos()
        val canonical = drawCanonical(board)
        // 비스듬한 네 모서리(a1,h1,h8,a8): 위쪽(h8,a8)이 좁아 보이게(원근)
        val dst = floatArrayOf(120f, 880f, 900f, 850f, 760f, 150f, 200f, 120f)
        val warped = warp(canonical, dst)
        val cal = BoardCalibration.fromCorners(Pair(dst[0].toDouble(), dst[1].toDouble()), Pair(dst[2].toDouble(), dst[3].toDouble()), Pair(dst[4].toDouble(), dst[5].toDouble()), Pair(dst[6].toDouble(), dst[7].toDouble()))
        val bright = BoardSampler.sampleBrightness(warped, cal)
        val fit = CalibrationFit.fromStartingPosition(bright)
        val obs = toObs(bright, fit)
        assertEquals("비스듬한 사진에서도 시작 배치를 틀리지 않고 읽어야 함", emptyList<SetupCheck.Mismatch>(), SetupCheck.check(obs))
    }

    @Test fun recognizesAQuietMoveACaptureAndCastlingThroughTheFullPipeline() {
        var board = Board.startPos()
        val dst = floatArrayOf(60f, 900f, 940f, 900f, 940f, 60f, 60f, 60f) // 거의 정면(원근 약간)
        val cal = BoardCalibration.fromCorners(Pair(dst[0].toDouble(), dst[1].toDouble()), Pair(dst[2].toDouble(), dst[3].toDouble()), Pair(dst[4].toDouble(), dst[5].toDouble()), Pair(dst[6].toDouble(), dst[7].toDouble()))

        fun photoObs(b: Board, fit: CalibrationFit.Fit): Array<SquareObs> {
            val warped = warp(drawCanonical(b), dst)
            return toObs(BoardSampler.sampleBrightness(warped, cal), fit)
        }

        // 보정: 시작 배치 사진 한 장에서 기준을 뽑음
        val calibFit = CalibrationFit.fromStartingPosition(BoardSampler.sampleBrightness(warp(drawCanonical(board), dst), cal))

        // 1) 조용한 수: e2-e4
        val afterE4 = board.clone(); afterE4.applyMove(Move(parseSquareName("e2")!!, parseSquareName("e4")!!))
        val mv1 = MoveInference.infer(board, photoObs(afterE4, calibFit))
        assertEquals(Move(parseSquareName("e2")!!, parseSquareName("e4")!!), mv1)
        board = afterE4

        // 2) d7-d5, 그다음 3) exd5 (포획)
        val afterD5 = board.clone(); afterD5.applyMove(Move(parseSquareName("d7")!!, parseSquareName("d5")!!))
        assertEquals(Move(parseSquareName("d7")!!, parseSquareName("d5")!!), MoveInference.infer(board, photoObs(afterD5, calibFit)))
        board = afterD5
        val afterExd5 = board.clone(); afterExd5.applyMove(Move(parseSquareName("e4")!!, parseSquareName("d5")!!))
        assertEquals(Move(parseSquareName("e4")!!, parseSquareName("d5")!!), MoveInference.infer(board, photoObs(afterExd5, calibFit)))
        board = afterExd5

        // 흑이 아무 수나 하나 둠(백 차례가 되돌아오게) — a7-a6
        val afterA6 = board.clone(); afterA6.applyMove(Move(parseSquareName("a7")!!, parseSquareName("a6")!!))
        assertEquals(Move(parseSquareName("a7")!!, parseSquareName("a6")!!), MoveInference.infer(board, photoObs(afterA6, calibFit)))
        board = afterA6

        // 4) 캐슬링(킹사이드)이 가능하도록 길을 비우고, 그 수를 사진에서 인식하는지
        for (s in listOf("g1", "f1")) board.sq[parseSquareName(s)!!] = null
        val afterCastle = board.clone(); afterCastle.applyMove(Move(parseSquareName("e1")!!, parseSquareName("g1")!!))
        assertEquals(Move(parseSquareName("e1")!!, parseSquareName("g1")!!), MoveInference.infer(board, photoObs(afterCastle, calibFit)))
    }

    /**
     * "체스판(또는 체스판이 보이는 화면)이 어느 쪽으로 돌아가 있든, 네 모서리를 시계 방향으로만 누르면 돼요"
     * 를 그대로 흉내 냄: 사용자가 a1 이 아니라 h8(180도 반대편) 또는 h1(90도 옆)부터 시계 방향으로 누른
     * 상황을 만들고, 자동 방향 감지 + 그 뒤 수 추론까지 전체 사슬이 여전히 맞게 동작하는지 확인합니다.
     * (예: 온라인 체스 사이트가 "검은 쪽이 아래로 오게" 180도 뒤집어 보여 주는 화면을 찍은 경우에 해당)
     */
    @Test fun recognizesMovesWhenTheUserStartedTappingFromADifferentCornerOfARotatedBoard() {
        val dst = floatArrayOf(60f, 900f, 940f, 900f, 940f, 60f, 60f, 60f) // 실제 이미지 속 a1,h1,h8,a8 순서(참값)
        for (shift in 1..3) {
            // 사용자가 (a1,h1,h8,a8) 순서를 shift 칸만큼 밀어서(그래도 시계 방향은 그대로) 누른 상황
            val rotatedDst = FloatArray(8) { i -> dst[(i + shift * 2) % 8] }
            val cal = BoardCalibration.fromCorners(
                Pair(rotatedDst[0].toDouble(), rotatedDst[1].toDouble()), Pair(rotatedDst[2].toDouble(), rotatedDst[3].toDouble()),
                Pair(rotatedDst[4].toDouble(), rotatedDst[5].toDouble()), Pair(rotatedDst[6].toDouble(), rotatedDst[7].toDouble()),
            )
            val board = Board.startPos()
            val rawBright = BoardSampler.sampleBrightness(warp(drawCanonical(board), dst), cal)
            val detected = OrientationDetect.detect(rawBright)
            assertEquals("shift=$shift 표준 배치와 어긋나는 칸이 없어야 함", 0, detected.mismatches)
            assertTrue("shift=$shift 돌아간 걸 알아챘어야 함(그대로는 아닐 것)", shift == 0 || detected.orientationIndex != 0)

            // 그 방향으로 맞춘 채, 조용한 수 하나를 사진에서 여전히 올바르게 알아내는지
            val afterE4 = board.clone(); afterE4.applyMove(Move(parseSquareName("e2")!!, parseSquareName("e4")!!))
            val photoBright = OrientationDetect.remapByIndex(BoardSampler.sampleBrightness(warp(drawCanonical(afterE4), dst), cal), detected.orientationIndex)
            val obs = toObs(photoBright, detected.fit)
            assertEquals("shift=$shift", Move(parseSquareName("e2")!!, parseSquareName("e4")!!), MoveInference.infer(board, obs))
        }
    }

    @Test fun returnsNullRatherThanGuessingWhenThePhotoIsTooDarkToTrust() {
        val board = Board.startPos()
        val dst = floatArrayOf(60f, 900f, 940f, 900f, 940f, 60f, 60f, 60f)
        val cal = BoardCalibration.fromCorners(Pair(dst[0].toDouble(), dst[1].toDouble()), Pair(dst[2].toDouble(), dst[3].toDouble()), Pair(dst[4].toDouble(), dst[5].toDouble()), Pair(dst[6].toDouble(), dst[7].toDouble()))
        val calibFit = CalibrationFit.fromStartingPosition(BoardSampler.sampleBrightness(warp(drawCanonical(board), dst), cal))
        // 사진이 아예 새까맣게 나왔다고 가정(렌즈 가림 등) — 모든 칸이 "같은 어두운 값" → 전부 EMPTY 로도 WHITE/BLACK 어느 쪽으로도 안 몰리게
        val allBlack = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLACK) }
        val bright = BoardSampler.sampleBrightness(allBlack, cal)
        val obs = toObs(bright, calibFit)
        assertNull("설명할 수 없는 관찰은 추측하지 말아야 함", MoveInference.infer(board, obs))
    }
}
