package com.selfcheck.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 카메라로 본 "칸마다 비었는지/흰·검 기물인지"만으로 실제 둔 수를 추론하는 로직 시험.
 * 전부 합성(가짜) 관찰값으로 시험합니다 — 진짜 카메라·조명·체스판으로는 이 샌드박스에서 시험할 수 없고
 * (실제 기기에서 확인 못함), 이 시험은 "관찰이 이랬으면 추론 로직이 맞는 결론을 내는지"만 봅니다.
 */
class ChessVisionTest {
    // ---------------------------------------------------------------- 칸 분류
    @Test fun classifyOccupancyAndColor() {
        assertEquals(SquareObs.EMPTY, SquareClassifier.classify(now = 100.0, emptyBaseline = 98.0, midpoint = 128.0))      // 거의 그대로면 빈 칸
        assertEquals(SquareObs.WHITE, SquareClassifier.classify(now = 230.0, emptyBaseline = 100.0, midpoint = 128.0))    // 어두운 빈칸 위에 밝은 기물
        assertEquals(SquareObs.BLACK, SquareClassifier.classify(now = 10.0, emptyBaseline = 220.0, midpoint = 128.0))     // 밝은 빈칸 위에 어두운 기물
        assertEquals(SquareObs.UNKNOWN, SquareClassifier.classify(now = 135.0, emptyBaseline = 60.0, midpoint = 128.0))   // 점유는 확실해도 색이 애매
        assertFalse(SquareClassifier.occupied(now = 101.0, emptyBaseline = 100.0, threshold = 24.0))
        assertTrue(SquareClassifier.occupied(now = 126.0, emptyBaseline = 100.0, threshold = 24.0))
    }

    // ---------------------------------------------------------------- 보정 (시작 배치 한 프레임에서 밝기 기준 뽑기)
    @Test fun lightDarkSquareConvention() {
        assertFalse("a1은 어두운 칸", CalibrationFit.isLightSquare(parseSquareName("a1")!!))
        assertTrue("h1은 밝은 칸", CalibrationFit.isLightSquare(parseSquareName("h1")!!))
        assertTrue("a8은 밝은 칸", CalibrationFit.isLightSquare(parseSquareName("a8")!!))
        assertFalse("h8은 어두운 칸", CalibrationFit.isLightSquare(parseSquareName("h8")!!))
    }

    @Test fun calibrationFitFromSyntheticStartingFrame() {
        // 가짜 조명: 밝은 빈칸=200, 어두운 빈칸=80, 흰 기물=235, 검은 기물=30 (기물이 또렷이 다름)
        val bright = DoubleArray(64) { i ->
            val p = Board.startPos().sq[i]
            when { p == null -> if (CalibrationFit.isLightSquare(i)) 200.0 else 80.0; p.side == Side.WHITE -> 235.0; else -> 30.0 }
        }
        val fit = CalibrationFit.fromStartingPosition(bright)
        assertEquals(200.0, fit.emptyBaseline[parseSquareName("d5")!!], 1e-9)  // d5 는 밝은 칸
        assertEquals(80.0, fit.emptyBaseline[parseSquareName("d4")!!], 1e-9)   // d4 는 어두운 칸(기준값은 칸 색으로만 정해짐)
        assertEquals((235.0 + 30.0) / 2, fit.midpoint, 1e-9)
        assertTrue(fit.occThreshold in 10.0..40.0)
        // 이 기준으로 시작 배치 그대로를 다시 분류하면 완벽히 맞아야 함
        val obs = Array(64) { i -> SquareClassifier.classify(bright[i], fit.emptyBaseline[i], fit.midpoint, fit.occThreshold) }
        assertTrue(SetupCheck.check(obs).isEmpty())
    }

    // ---------------------------------------------------------------- 시작 배치 확인
    @Test fun setupCheckFindsNoMismatchForCorrectStartingPosition() {
        val obs = Array(64) { i -> val p = Board.startPos().sq[i]; if (p == null) SquareObs.EMPTY else if (p.side == Side.WHITE) SquareObs.WHITE else SquareObs.BLACK }
        assertTrue(SetupCheck.check(obs).isEmpty())
    }

    @Test fun setupCheckReportsExactlyTheWrongSquares() {
        val obs = Array(64) { i -> val p = Board.startPos().sq[i]; if (p == null) SquareObs.EMPTY else if (p.side == Side.WHITE) SquareObs.WHITE else SquareObs.BLACK }
        obs[parseSquareName("e2")!!] = SquareObs.EMPTY   // e2 폰을 안 놓음
        obs[parseSquareName("e4")!!] = SquareObs.WHITE   // 대신 e4 에 놓음
        val mm = SetupCheck.check(obs)
        assertEquals(2, mm.size)
        assertTrue(mm.any { it.square == parseSquareName("e2") && it.expected == SquareObs.WHITE && it.observed == SquareObs.EMPTY })
        assertTrue(mm.any { it.square == parseSquareName("e4") && it.expected == SquareObs.EMPTY && it.observed == SquareObs.WHITE })
    }

    @Test fun setupCheckIgnoresUnknownSquares() {
        val obs = Array(64) { SquareObs.UNKNOWN }
        assertTrue(SetupCheck.check(obs).isEmpty())   // 전부 모르면 "틀렸다"고 하지 않음(걸러낼 근거가 없으므로)
    }

    // ---------------------------------------------------------------- 수 추론
    private fun observe(board: Board): Array<SquareObs> = Array(64) { i -> val p = board.sq[i]; if (p == null) SquareObs.EMPTY else if (p.side == Side.WHITE) SquareObs.WHITE else SquareObs.BLACK }

    @Test fun infersASimpleQuietMove() {
        val board = Board.startPos()
        val after = board.clone(); after.applyMove(Move(parseSquareName("e2")!!, parseSquareName("e4")!!))
        val inferred = MoveInference.infer(board, observe(after))
        assertEquals(Move(parseSquareName("e2")!!, parseSquareName("e4")!!), inferred)
    }

    @Test fun infersAKnightJump() {
        val board = Board.startPos()
        val after = board.clone(); after.applyMove(Move(parseSquareName("g1")!!, parseSquareName("f3")!!))
        assertEquals(Move(parseSquareName("g1")!!, parseSquareName("f3")!!), MoveInference.infer(board, observe(after)))
    }

    @Test fun infersACapture() {
        val start = Board.startPos()
        start.applyMove(Move(parseSquareName("e2")!!, parseSquareName("e4")!!))   // 1.e4
        start.applyMove(Move(parseSquareName("d7")!!, parseSquareName("d5")!!))   // 1...d5 (백 폰과 마주봄)
        val board = start // 이제 백 차례, e4 폰이 d5 폰을 잡을 수 있음
        val after = board.clone(); after.applyMove(Move(parseSquareName("e4")!!, parseSquareName("d5")!!)) // 2.exd5
        assertEquals(Move(parseSquareName("e4")!!, parseSquareName("d5")!!), MoveInference.infer(board, observe(after)))
    }

    @Test fun infersCastlingKingsideAndQueenside() {
        val board = Board.startPos()
        for (s in listOf("f1", "g1", "f8", "g8")) board.sq[parseSquareName(s)!!] = null
        val afterK = board.clone(); afterK.applyMove(Move(parseSquareName("e1")!!, parseSquareName("g1")!!))
        assertEquals(Move(parseSquareName("e1")!!, parseSquareName("g1")!!), MoveInference.infer(board, observe(afterK)))

        val board2 = Board.startPos()
        for (s in listOf("b1", "c1", "d1", "b8", "c8", "d8")) board2.sq[parseSquareName(s)!!] = null
        val afterQ = board2.clone(); afterQ.applyMove(Move(parseSquareName("e1")!!, parseSquareName("c1")!!))
        assertEquals(Move(parseSquareName("e1")!!, parseSquareName("c1")!!), MoveInference.infer(board2, observe(afterQ)))
    }

    @Test fun infersEnPassant() {
        val board = Board.fromFen("rnbqkbnr/1pp1pppp/p7/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 3")
        val after = board.clone(); after.applyMove(Move(parseSquareName("e5")!!, parseSquareName("d6")!!))
        assertEquals(Move(parseSquareName("e5")!!, parseSquareName("d6")!!), MoveInference.infer(board, observe(after)))
    }

    @Test fun promotionIsAmbiguousWithoutAHintAndResolvedWithOne() {
        val board = Board.empty()
        board.sq[parseSquareName("e7")!!] = Piece(PieceType.PAWN, Side.WHITE)
        board.sq[parseSquareName("e1")!!] = Piece(PieceType.KING, Side.WHITE)
        board.sq[parseSquareName("a8")!!] = Piece(PieceType.KING, Side.BLACK)
        board.sideToMove = Side.WHITE
        val afterRaw = board.clone(); afterRaw.sq[parseSquareName("e8")!!] = Piece(PieceType.QUEEN, Side.WHITE); afterRaw.sq[parseSquareName("e7")!!] = null
        val obs = observe(afterRaw)
        assertNull(MoveInference.infer(board, obs))   // 색까지만 보이니 퀸/룩/비숍/나이트 중 어느 건지 모름
        assertTrue(MoveInference.isAmbiguousPromotion(board, obs))
        assertEquals(Move(parseSquareName("e7")!!, parseSquareName("e8")!!, PieceType.QUEEN), MoveInference.infer(board, obs, PieceType.QUEEN))
        assertEquals(Move(parseSquareName("e7")!!, parseSquareName("e8")!!, PieceType.KNIGHT), MoveInference.infer(board, obs, PieceType.KNIGHT))
    }

    @Test fun returnsNullWhenNoLegalMoveMatchesTheObservation() {
        val board = Board.startPos()
        val garbage = observe(board); garbage[parseSquareName("a1")!!] = SquareObs.EMPTY; garbage[parseSquareName("d5")!!] = SquareObs.WHITE // 룩이 순간이동한 척
        assertNull(MoveInference.infer(board, garbage))
        assertFalse(MoveInference.isAmbiguousPromotion(board, garbage))
    }

    // ---------------------------------------------------------------- 보정 방향 자동 감지 (물리 보드·화면 공통)
    @Test fun eightSymmetriesAreDistinctBijectionsOfTheGrid() {
        val seen = HashSet<List<Pair<Pair<Int, Int>, Pair<Int, Int>>>>()
        for (sym in OrientationDetect.SYMMETRIES) {
            // (입력, 출력) 짝 전부: 이게 서로 달라야 "다른 대칭"인 거지, 출력 칸들의 집합은 어느 대칭이든
            // 어차피 64칸 전부라 서로 같아서(전단사라서) 구별이 안 됨
            val pairs = (0 until 8).flatMap { f -> (0 until 8).map { r -> (f to r) to sym(f, r) } }
            val outputs = pairs.map { it.second }
            assertEquals("64칸을 겹침 없이 전부 가리켜야 함", 64, outputs.toSet().size)
            for ((_, out) in pairs) assertTrue("범위 밖: $out", out.first in 0..7 && out.second in 0..7)
            assertTrue("여덟 대칭이 서로 달라야 함", seen.add(pairs))
        }
    }

    private fun syntheticStartBrightness(): DoubleArray = DoubleArray(64) { i ->
        val p = Board.startPos().sq[i]
        when { p == null -> if (CalibrationFit.isLightSquare(i)) 200.0 else 80.0; p.side == Side.WHITE -> 235.0; else -> 30.0 }
    }

    /** scrambled[sq(sym(f,r))] = trueBright[sq(f,r)] — "진짜 (f,r) 칸의 밝기가, sym 이 가리키는 자리에서 찍혔다" */
    private fun scrambleBy(trueBright: DoubleArray, sym: (Int, Int) -> Pair<Int, Int>): DoubleArray {
        val out = DoubleArray(64)
        for (f in 0 until 8) for (r in 0 until 8) { val (sf, sr) = sym(f, r); out[squareOf(sf, sr)] = trueBright[squareOf(f, r)] }
        return out
    }

    @Test fun detectRecoversTheTrueRotationWhenUserStartedTappingFromADifferentCorner() {
        // 네 가지 "회전"(거울상 아님)으로 일부러 섞어서 "사용자가 다른 모서리부터 시계 방향으로 눌렀다"는
        // 상황을 흉내 냄. detect() 는 회전만 찾아보므로(설계상 거울상은 아예 후보에 없음) 정확히 되찾아야 함.
        val trueBright = syntheticStartBrightness()
        for ((symIdx, sym) in OrientationDetect.ROTATIONS.withIndex()) {
            val scrambled = scrambleBy(trueBright, sym)
            val result = OrientationDetect.detect(scrambled)
            assertEquals("회전 #$symIdx 를 되찾아야 함", 0, result.mismatches)
            assertEquals("회전 #$symIdx 색인", symIdx, result.orientationIndex)
            for (i in 0 until 64) assertEquals("회전 #$symIdx 칸 $i", trueBright[i], result.remappedBrightness[i], 1e-9)
        }
    }

    @Test fun detectPrefersIdentityWhenAlreadyCorrect() {
        assertEquals(0, OrientationDetect.detect(syntheticStartBrightness()).orientationIndex)
    }

    @Test fun identityAndAPureMirrorAreIndistinguishableByOccupancyAlone_whichIsWhyDetectOnlySearchesRotations() {
        // 설계 근거를 그대로 시험으로 남겨 둠: 표준 시작 배치는 "좌우 뒤집기"를 적용해도 점유·색 패턴이
        // 완전히 똑같아 보입니다(퀸 d1 과 킹 e1 이 서로 자리를 바꿔도 "흰 기물이 있다"는 건 똑같으니까요).
        // 그래서 거울상은 detect() 의 후보에서 아예 뺐습니다(ROTATIONS 만 찾아봄).
        val trueBright = syntheticStartBrightness()
        val mirrorSym = OrientationDetect.SYMMETRIES[4] // 좌우 뒤집기
        val mirrored = scrambleBy(trueBright, mirrorSym)
        val fitMirrored = CalibrationFit.fromStartingPosition(mirrored)
        val obsMirrored = Array(64) { i -> SquareClassifier.classify(mirrored[i], fitMirrored.emptyBaseline[i], fitMirrored.midpoint, fitMirrored.occThreshold) }
        assertTrue("좌우 뒤집힌 것도 '표준 배치'로 보여서 어긋난 칸이 없어야 함(그래서 못 가려냄)", SetupCheck.check(obsMirrored).isEmpty())
    }

    @Test fun unknownSquaresDoNotBlockAMatch() {
        val board = Board.startPos()
        val after = board.clone(); after.applyMove(Move(parseSquareName("e2")!!, parseSquareName("e4")!!))
        val obs = observe(after)
        // 보드 반대쪽 구석 몇 칸이 "확신 없음"이어도(그림자·반사 등으로) 추론에는 지장 없어야 함
        obs[parseSquareName("a8")!!] = SquareObs.UNKNOWN; obs[parseSquareName("h8")!!] = SquareObs.UNKNOWN
        assertEquals(Move(parseSquareName("e2")!!, parseSquareName("e4")!!), MoveInference.infer(board, obs))
    }
}
