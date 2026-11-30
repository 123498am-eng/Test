package com.selfcheck.app

import android.graphics.Bitmap

/**
 * 카메라로 체스판을 "본 뒤" 수를 알아내는 방법.
 *
 * 기물 모양(이건 나이트, 이건 비숍)을 사진만 보고 분류하지 않습니다 — 학습된 모델 없이는 믿을 만하게
 * 못 하고, 이 프로젝트엔 그런 모델도 학습 사진도 없습니다. 대신:
 *  1) 맨 처음 "표준 시작 배치"(또는 사용자가 맞춰 둔 배치)를 **확인**받아서 어떤 기물이 어디 있는지 확실히 압니다.
 *  2) 그 다음부터는 매 프레임 "각 칸이 비었는지, 희거나 검은 무언가가 있는지"만 봅니다(기물 종류는 안 봄 — 이건
 *     한 칸짜리 밝기 비교라서 훨씬 믿을 만합니다).
 *  3) 바뀐 칸들의 패턴이 "지금 둘 수 있는 합법 수" 중 정확히 하나와 들어맞으면 그 수가 둬졌다고 판단합니다
 *     (그 수를 두면 어떤 기물이 어디로 가는지는 이미 아는 배치 + 체스 규칙으로 압니다 — 기물 모양을 볼 필요가 없어짐).
 *  4) 들어맞는 수가 0개나 2개 이상이면(승진은 늘 4개 후보가 나옴) **추측하지 않고** 다시 확인을 받습니다.
 */

/** 한 칸을 봤을 때의 관찰값. UNKNOWN 은 "확신이 안 섬"이라는 뜻으로, 그 칸은 수 추론에서 그냥 빠집니다(틀리게 걸러내지 않도록). */
enum class SquareObs { EMPTY, WHITE, BLACK, UNKNOWN }

/** 체스판 네 모서리의 이미지 좌표로 64칸 각각이 이미지의 어디에 있는지 계산 (호모그래피 기반) */
class BoardCalibration private constructor(private val imgFromGrid: Homography) {
    /** file,rank(0~7, a1=(0,0)) 칸의 중심 이미지 좌표 */
    fun squareCenter(file: Int, rank: Int): Pair<Double, Double> = imgFromGrid.apply(Pair(file + 0.5, rank + 0.5))

    /** sq 인덱스(0..63) 순서로 64칸의 중심 이미지 좌표 */
    fun allSquareCenters(): List<Pair<Double, Double>> = (0 until 64).map { squareCenter(fileOf(it), rankOf(it)) }

    /** 한 칸의 네 귀퉁이 이미지 좌표(둘레를 그릴 때 등에 씀), file,rank 는 그 칸의 a1 쪽(왼쪽 아래) 기준 */
    fun squareCorners(file: Int, rank: Int): List<Pair<Double, Double>> =
        listOf(Pair(file.toDouble(), rank.toDouble()), Pair(file + 1.0, rank.toDouble()), Pair(file + 1.0, rank + 1.0), Pair(file.toDouble(), rank + 1.0)).map { imgFromGrid.apply(it) }

    companion object {
        /**
         * corners: 흰 쪽에서 봤을 때 "왼쪽 아래(a1) → 오른쪽 아래(h1) → 오른쪽 위(h8) → 왼쪽 위(a8)" 시계 방향
         * 순서로 사용자가 누른 네 점(이미지 좌표, 픽셀 단위).
         */
        fun fromCorners(a1: Pair<Double, Double>, h1: Pair<Double, Double>, h8: Pair<Double, Double>, a8: Pair<Double, Double>): BoardCalibration {
            val grid = listOf(Pair(0.0, 0.0), Pair(8.0, 0.0), Pair(8.0, 8.0), Pair(0.0, 8.0))
            return BoardCalibration(Homography.fromQuad(grid, listOf(a1, h1, h8, a8)))
        }
    }
}

/** 사진(Bitmap)에서 칸마다 밝기를 재는 부분 — 안드로이드 Bitmap 이 필요해서 ChessActivity 와 시험 코드가 함께 씀 */
object BoardSampler {
    fun sampleBrightness(bmp: Bitmap, cal: BoardCalibration): DoubleArray {
        val out = DoubleArray(64)
        for (i in 0 until 64) { val (cx, cy) = cal.squareCenter(fileOf(i), rankOf(i)); out[i] = sampleRegionLuma(bmp, cx, cy) }
        return out
    }

    fun sampleRegionLuma(bmp: Bitmap, cx: Double, cy: Double, radius: Int = 10, step: Int = 4): Double {
        var sum = 0.0; var n = 0
        val x0 = cx.toInt(); val y0 = cy.toInt()
        var dy = -radius
        while (dy <= radius) {
            var dx = -radius
            while (dx <= radius) {
                val x = x0 + dx; val y = y0 + dy
                if (x in 0 until bmp.width && y in 0 until bmp.height) {
                    val c = bmp.getPixel(x, y)
                    sum += 0.299 * ((c shr 16) and 0xff) + 0.587 * ((c shr 8) and 0xff) + 0.114 * (c and 0xff); n++
                }
                dx += step
            }
            dy += step
        }
        return if (n > 0) sum / n else 128.0
    }
}

/**
 * 보정된 사진 한 장 → (설정 확인 단계면) 방향 자동 감지 결과, (게임 중이면) 64칸 관찰값.
 * 카메라로 찍든 화면을 캡처하든 사진 한 장을 처리하는 방법은 완전히 같아서, 두 화면([ChessActivity]·
 * [ChessScreenActivity])이 이 하나의 함수를 같이 씁니다(따로 구현해서 서로 어긋나는 버그를 막음).
 */
object ChessFrame {
    data class SetupResult(val fit: CalibrationFit.Fit, val orientationIndex: Int, val mismatches: Int)

    fun confirmSetup(bmp: Bitmap, cal: BoardCalibration): SetupResult {
        val rawBright = BoardSampler.sampleBrightness(bmp, cal)
        val detected = OrientationDetect.detect(rawBright)
        val obs = Array(64) { i -> SquareClassifier.classify(detected.remappedBrightness[i], detected.fit.emptyBaseline[i], detected.fit.midpoint, detected.fit.occThreshold) }
        return SetupResult(detected.fit, detected.orientationIndex, SetupCheck.check(obs).size)
    }

    fun observe(bmp: Bitmap, cal: BoardCalibration, fit: CalibrationFit.Fit, orientationIndex: Int): Array<SquareObs> {
        val rawBright = BoardSampler.sampleBrightness(bmp, cal)
        val bright = OrientationDetect.remapByIndex(rawBright, orientationIndex)
        return Array(64) { i -> SquareClassifier.classify(bright[i], fit.emptyBaseline[i], fit.midpoint, fit.occThreshold) }
    }
}

/** 칸 하나의 밝기 측정값으로 "비었는지/흰 기물/검은 기물"을 판단 (추측이 애매하면 UNKNOWN) */
object SquareClassifier {
    /** now: 지금 밝기(0~255), emptyBaseline: 보정할 때(빈 보드) 이 칸의 밝기 */
    fun occupied(now: Double, emptyBaseline: Double, threshold: Double): Boolean = kotlin.math.abs(now - emptyBaseline) >= threshold

    /** midpoint: 이 보드·조명에서 "흰 기물이라 부를 밝기"와 "검은 기물이라 부를 밝기"의 중간값 */
    fun pieceColor(now: Double, midpoint: Double, margin: Double): SquareObs = when {
        now >= midpoint + margin -> SquareObs.WHITE
        now <= midpoint - margin -> SquareObs.BLACK
        else -> SquareObs.UNKNOWN
    }

    fun classify(now: Double, emptyBaseline: Double, midpoint: Double, occThreshold: Double = 24.0, colorMargin: Double = 12.0): SquareObs =
        if (!occupied(now, emptyBaseline, occThreshold)) SquareObs.EMPTY else pieceColor(now, midpoint, colorMargin)
}

object MoveInference {
    /**
     * board: 지금 알고 있는 실제 배치(바로 전까지 확인된 상태). after: 64칸(sq 인덱스 순서) 관찰값.
     * promotionHint: 승진 때 사용자에게 어떤 기물로 바꿨는지 물어봤다면 그 답.
     * 반환: 관찰과 맞아떨어지는 합법 수가 정확히 하나면 그 수, 아니면(0개나 여럿) null.
     * null 이면 — 틀릴 수 있으니 — **추측하지 말고** 사용자에게 보드를 확인시켜야 합니다.
     */
    fun infer(board: Board, after: Array<SquareObs>, promotionHint: PieceType? = null): Move? {
        require(after.size == 64) { "64칸짜리 관찰값이어야 해요" }
        val candidates = matchingMoves(board, after)
        val filtered = if (promotionHint != null) candidates.filter { it.promotion == null || it.promotion == promotionHint } else candidates
        return filtered.singleOrNull()
    }

    /** infer 가 null 일 때 원인이 "승진 기물 선택 모호"인지 (그렇다면 그것만 물어보면 됨) */
    fun isAmbiguousPromotion(board: Board, after: Array<SquareObs>): Boolean = ambiguousPromotionSquares(board, after) != null

    /** 승진 모호(후보가 전부 같은 from→to 인데 승진 기물만 다름)일 때 그 공통 (from, to), 아니면 null */
    fun ambiguousPromotionSquares(board: Board, after: Array<SquareObs>): Pair<Int, Int>? {
        val candidates = matchingMoves(board, after)
        if (candidates.size < 2 || candidates.any { it.promotion == null }) return null
        val squares = candidates.map { it.from to it.to }.toSet()
        return squares.singleOrNull()
    }

    private fun matchingMoves(board: Board, after: Array<SquareObs>): List<Move> = MoveGen.legalMoves(board).filter { matches(board, it, after) }

    private fun matches(board: Board, move: Move, after: Array<SquareObs>): Boolean {
        val sim = board.clone(); sim.applyMove(move)
        for (i in 0 until 64) {
            val obs = after[i]
            if (obs == SquareObs.UNKNOWN) continue
            val actual = sim.sq[i]
            val expect = when { actual == null -> SquareObs.EMPTY; actual.side == Side.WHITE -> SquareObs.WHITE; else -> SquareObs.BLACK }
            if (obs != expect) return false
        }
        return true
    }
}

/**
 * 체스판·조명마다 "빈 칸 밝기"와 "흰/검 기물 밝기"가 다르니, 매번 보정이 필요합니다.
 * 빈 보드를 따로 찍어 달라고 하지 않고, 표준 시작 배치(어차피 처음에 확인받는 화면)를 찍은 **한 프레임**에서
 * 바로 뽑아냅니다: 가운데 네 줄(3~6랭크)은 시작 배치에서 원래 비어 있고, 1~2랭크는 흰 기물, 7~8랭크는
 * 검은 기물이라는 걸 규칙으로 이미 알고 있으니까요.
 */
object CalibrationFit {
    data class Fit(val emptyBaseline: DoubleArray, val midpoint: Double, val occThreshold: Double)

    /** 체스판은 a1 이 어두운 칸, h1 이 밝은 칸 (표준 규칙: file+rank 가 짝수면 어두운 칸) */
    fun isLightSquare(sq: Int): Boolean = (fileOf(sq) + rankOf(sq)) % 2 == 1

    /** brightness: "표준 시작 배치로 놓여 있다"고 확인된 프레임에서 잰 64칸 밝기(0~255, sq 인덱스 순서) */
    fun fromStartingPosition(brightness: DoubleArray): Fit {
        require(brightness.size == 64) { "64칸짜리 밝기 배열이어야 해요" }
        val board = Board.startPos()
        val emptyLight = ArrayList<Double>(); val emptyDark = ArrayList<Double>()
        val white = ArrayList<Double>(); val black = ArrayList<Double>()
        for (i in 0 until 64) {
            val p = board.sq[i]
            when {
                p == null -> if (isLightSquare(i)) emptyLight += brightness[i] else emptyDark += brightness[i]
                p.side == Side.WHITE -> white += brightness[i]
                else -> black += brightness[i]
            }
        }
        val baseLight = emptyLight.average(); val baseDark = emptyDark.average()
        val baseline = DoubleArray(64) { i -> if (isLightSquare(i)) baseLight else baseDark }
        val whiteAvg = white.average(); val blackAvg = black.average()
        val midpoint = (whiteAvg + blackAvg) / 2
        // 점유 판정 문턱값: 기물 밝기가 그 칸의 빈 밝기와 얼마나 차이 나는지의 절반 정도 (너무 민감하거나 둔하지 않게 10~40 사이로 묶음)
        val gapWhite = kotlin.math.abs(whiteAvg - maxOf(baseLight, baseDark))
        val gapBlack = kotlin.math.abs(blackAvg - minOf(baseLight, baseDark))
        val occThreshold = (minOf(gapWhite, gapBlack) / 2).coerceIn(10.0, 40.0)
        return Fit(baseline, midpoint, occThreshold)
    }
}

/** 시작 배치 확인 화면에서 씀: 지금 관찰(occupied+색)이 표준 시작 배치와 칸칸이 맞는지, 안 맞으면 어느 칸이 다른지 */
object SetupCheck {
    data class Mismatch(val square: Int, val expected: SquareObs, val observed: SquareObs)

    fun check(observed: Array<SquareObs>, board: Board = Board.startPos()): List<Mismatch> {
        require(observed.size == 64)
        val out = ArrayList<Mismatch>()
        for (i in 0 until 64) {
            val obs = observed[i]
            if (obs == SquareObs.UNKNOWN) continue
            val p = board.sq[i]
            val expect = when { p == null -> SquareObs.EMPTY; p.side == Side.WHITE -> SquareObs.WHITE; else -> SquareObs.BLACK }
            if (obs != expect) out += Mismatch(i, expect, obs)
        }
        return out
    }
}

/**
 * 네 모서리를 "어디서부터" 눌렀는지는 몰라도 되게 해 줍니다 — 물리 체스판이든,
 * **본인의 다른 기기 화면에 뜬 체스판**(온라인 체스 사이트·앱이 상대에 따라 보드를 180도 뒤집어
 * 보여 주는 경우 포함)이든 마찬가지입니다. 보정 때 찍은 네 모서리 사진은 "칸 (0,0)이 첫 번째로
 * 누른 모서리"라는 **임의의** 가정으로 64칸 밝기를 뽑는데, 사용자가 실제로 어느 모서리부터
 * 눌렀느냐에 따라 그 가정이 0·90·180·270도 돌아가 있을 수 있습니다.
 *
 * 다만 "**시계 방향으로** 눌러 주세요"는 꼭 지켜야 합니다 — 시계 방향이라는 기준 자체가 좌우
 * 뒤집기(거울상)를 미리 배제해서, 표준 시작 배치의 색(흰/검)·점유 패턴만으로는 "그대로"와
 * "좌우만 뒤집힌 것"을 구별할 수 없는 문제(퀸과 킹처럼 같은 줄의 두 칸이 서로 자리를 바꿔도
 * 점유 패턴은 똑같아 보임)를 피합니다. 네 방향 회전은 서로 구별되므로(흰 기물이 있는 줄이
 * 통째로 달라져 보임) 이 네 가지 중에서만 고르면 안전합니다.
 */
object OrientationDetect {
    /** 네 방향 회전: (file,rank) 자리에 "실제로는" 어느 (file,rank) 가 있는지. 거울상(좌우·대각선 뒤집기)은
     * 일부러 넣지 않았습니다 — 표준 시작 배치만으로는 "그대로"와 구별되지 않을 수 있어서, 시계 방향으로만
     * 누르게 해서 아예 생기지 않게 막습니다. */
    val ROTATIONS: List<(Int, Int) -> Pair<Int, Int>> = listOf(
        { f, r -> f to r },                 // 그대로
        { f, r -> (7 - f) to (7 - r) },     // 180도 회전
        { f, r -> r to (7 - f) },           // 90도 회전
        { f, r -> (7 - r) to f },           // 270도 회전
    )

    /** 위 네 가지에 거울상 네 가지(좌우·상하·대각선·반대각선 뒤집기)를 더한 정사각형의 대칭 전부 8가지.
     * detect() 는 이 중 회전 네 가지만 찾아보지만, remapByIndex 는 여덟 가지 색인 전부를 받습니다. */
    val SYMMETRIES: List<(Int, Int) -> Pair<Int, Int>> = ROTATIONS + listOf(
        { f, r -> (7 - f) to r },           // 좌우 뒤집기
        { f, r -> f to (7 - r) },           // 상하 뒤집기
        { f, r -> r to f },                 // 대각선 뒤집기
        { f, r -> (7 - r) to (7 - f) },     // 반대각선 뒤집기
    )

    fun remapByIndex(bright: DoubleArray, orientationIndex: Int): DoubleArray {
        val sym = SYMMETRIES[orientationIndex]
        return DoubleArray(64) { i -> val f = fileOf(i); val r = rankOf(i); val (sf, sr) = sym(f, r); bright[squareOf(sf, sr)] }
    }

    data class Result(val orientationIndex: Int, val mismatches: Int, val fit: CalibrationFit.Fit, val remappedBrightness: DoubleArray)

    /**
     * rawBright: 네 모서리를 "(0,0)이 첫 번째로 누른 모서리"라는 임의의 가정으로 보정한 상태에서, 표준
     * 시작 배치라고 확인받은 순간 잰 64칸 밝기(사용자가 시계 방향으로 눌렀다고 전제). 네 가지 회전을 각각
     * 적용해 보고, 그 결과를 기준으로 다시 보정했을 때 표준 시작 배치와 어긋나는 칸이 가장 적은 것을
     * 고릅니다(여러 후보가 똑같이 좋아도 먼저 나온 걸 고름 — "그대로"가 첫 번째라 애매하면 돌리지 않는
     * 쪽을 선호).
     */
    fun detect(rawBright: DoubleArray): Result {
        var best: Result? = null
        for (idx in ROTATIONS.indices) {
            val remapped = remapByIndex(rawBright, idx)
            val fit = CalibrationFit.fromStartingPosition(remapped)
            val obs = Array(64) { i -> SquareClassifier.classify(remapped[i], fit.emptyBaseline[i], fit.midpoint, fit.occThreshold) }
            val mismatches = SetupCheck.check(obs).size
            if (best == null || mismatches < best.mismatches) best = Result(idx, mismatches, fit, remapped)
        }
        return best!!
    }
}
