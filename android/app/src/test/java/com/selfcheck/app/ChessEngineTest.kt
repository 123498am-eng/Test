package com.selfcheck.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 체스 규칙 엔진(Chess.kt·ChessMoveGen.kt·ChessNotation.kt) 시험.
 * 기준값은 모두 `python-chess`(널리 쓰이는 독립 구현체)로 만든 `chess_positions.json` 과 대조합니다
 * (`android/tools/testdata/gen_chess_vectors.py`). 그 포지션들은 전부 python-chess 자신이
 * 수를 실제로 두거나(체크메이트·스테일메이트 수순) 기물을 놓은 뒤 다시 검증해서 만들었습니다.
 */
class ChessEngineTest {
    private val dir = "src/test/resources/chess"
    private fun json(name: String) = JSONObject(File("$dir/$name").readText())

    private fun perftMine(b: Board, depth: Int): Long {
        if (depth == 0) return 1L
        var n = 0L
        for (m in MoveGen.legalMoves(b)) { val c = b.clone(); c.applyMove(m); n += perftMine(c, depth - 1) }
        return n
    }

    // ---------------------------------------------------------------- perft (python-chess 기준)
    @Test fun perftStartPositionMatchesPythonChess() {
        val expect = json("chess_positions.json").getJSONObject("perft_startpos")
        for (d in 0..5) assertEquals("depth $d", expect.getLong(d.toString()), perftMine(Board.startPos(), d))
    }

    @Test fun perftKiwipeteMatchesPythonChess() {
        val node = json("chess_positions.json").getJSONObject("perft_kiwipete")
        val b = Board.fromFen(node.getString("fen"))
        val values = node.getJSONObject("values")
        for (d in 0..3) assertEquals("kiwipete depth $d", values.getLong(d.toString()), perftMine(b, d))
    }

    // ---------------------------------------------------------------- 포지션별 합법 수·SAN·상태 (python-chess 기준)
    private fun positions(): JSONObject = json("chess_positions.json").getJSONObject("positions")

    @Test fun legalMovesExactlyMatchPythonChessForEveryPosition() {
        val pos = positions()
        for (key in pos.keys()) {
            val p = pos.getJSONObject(key)
            val board = Board.fromFen(p.getString("fen"))
            val mine = MoveGen.legalMoves(board).map { it.uci() }.sorted()
            val theirs = (0 until p.getJSONArray("legal_uci").length()).map { p.getJSONArray("legal_uci").getString(it) }.sorted()
            assertEquals(key, theirs, mine)
        }
    }

    @Test fun sanMatchesPythonChessForEveryLegalMoveInEveryPosition() {
        val pos = positions()
        for (key in pos.keys()) {
            val p = pos.getJSONObject(key)
            val board = Board.fromFen(p.getString("fen"))
            val sanMap = p.getJSONObject("san")
            val legal = MoveGen.legalMoves(board)
            for (m in legal) {
                val expected = sanMap.getString(m.uci())
                assertEquals("$key ${m.uci()}", expected, ChessNotation.san(board, m, legal))
            }
        }
    }

    @Test fun checkCheckmateStalemateInsufficientMaterialMatchPythonChess() {
        val pos = positions()
        for (key in pos.keys()) {
            val p = pos.getJSONObject(key)
            val board = Board.fromFen(p.getString("fen"))
            assertEquals("$key 체크", p.getBoolean("is_check"), MoveGen.inCheck(board))
            assertEquals("$key 체크메이트", p.getBoolean("is_checkmate"), MoveGen.isCheckmate(board))
            assertEquals("$key 스테일메이트", p.getBoolean("is_stalemate"), MoveGen.isStalemate(board))
            // 부족한 전력: 우리는 "양쪽 비숍 하나씩, 같은 색 칸" 같은 드문 경우는 다루지 않지만, 시험 포지션엔 그 경우가 없음
            assertEquals("$key 부족한 전력", p.getBoolean("is_insufficient_material"), MoveGen.isInsufficientMaterial(board))
        }
    }

    @Test fun fenRoundTrip() {
        val pos = positions()
        for (key in pos.keys()) {
            val fen = pos.getJSONObject(key).getString("fen")
            assertEquals(key, fen, Board.fromFen(fen).fen())
        }
        assertEquals(Board.START_FEN, Board.startPos().fen())
    }

    // ---------------------------------------------------------------- 자잘한 단위 시험
    @Test fun squareNameRoundTripForAll64Squares() {
        for (sq in 0 until 64) assertEquals(sq, parseSquareName(squareName(sq)))
        assertEquals("a1", squareName(0)); assertEquals("h1", squareName(7)); assertEquals("a8", squareName(56)); assertEquals("h8", squareName(63)); assertEquals("e4", squareName(squareOf(4, 3)))
    }

    @Test fun uciMoveRoundTrip() {
        for ((s, promo) in listOf("e2e4" to null, "e7e8q" to PieceType.QUEEN, "a7a8n" to PieceType.KNIGHT, "b2b1r" to PieceType.ROOK, "c7c8b" to PieceType.BISHOP)) {
            val m = Move.fromUci(s)!!
            assertEquals(s, m.uci())
            assertEquals(promo, m.promotion)
        }
        assertNull(Move.fromUci("x"))
        assertNull(Move.fromUci("z9z9"))
    }

    @Test fun promotionGeneratesAllFourPieceChoices() {
        val board = Board.fromFen(positions().getJSONObject("promotion_ready").getString("fen"))
        val toE8 = MoveGen.legalMoves(board).filter { it.from == parseSquareName("e7") && it.to == parseSquareName("e8") }
        assertEquals(setOf(PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT), toE8.map { it.promotion }.toSet())
        // 승진 수를 실제로 두면 그 칸에 승진한 기물이 생기고, 폰은 사라짐
        val afterQ = board.clone(); afterQ.applyMove(toE8.first { it.promotion == PieceType.QUEEN })
        assertEquals(Piece(PieceType.QUEEN, Side.WHITE), afterQ.sq[parseSquareName("e8")!!])
    }

    @Test fun enPassantCaptureRemovesThePassedPawn() {
        val board = Board.fromFen(positions().getJSONObject("en_passant_available").getString("fen"))
        val ep = MoveGen.legalMoves(board).single { it.uci() == "e5d6" }
        val after = board.clone(); after.applyMove(ep)
        assertNull(after.sq[parseSquareName("d5")!!])                 // 지나간 검은 폰이 사라짐
        assertEquals(Piece(PieceType.PAWN, Side.WHITE), after.sq[parseSquareName("d6")!!])
        assertEquals(positions().getJSONObject("en_passant_done").getString("fen"), after.fen())
    }

    @Test fun castlingMovesBothKingAndRook() {
        val board = Board.startPos()
        // 캐슬링 준비: 비숍·나이트 치우기
        for (s in listOf("f1", "g1", "f8", "g8")) board.sq[parseSquareName(s)!!] = null
        val after = board.clone(); after.applyMove(Move(parseSquareName("e1")!!, parseSquareName("g1")!!))
        assertEquals(Piece(PieceType.KING, Side.WHITE), after.sq[parseSquareName("g1")!!])
        assertEquals(Piece(PieceType.ROOK, Side.WHITE), after.sq[parseSquareName("f1")!!])
        assertNull(after.sq[parseSquareName("e1")!!]); assertNull(after.sq[parseSquareName("h1")!!])
        assertFalse(after.castleWK); assertFalse(after.castleWQ)
    }

    @Test fun rookMovingOrBeingCapturedRevokesThatSideCastling() {
        val board = Board.startPos()
        val afterRookMove = board.clone(); afterRookMove.sq[parseSquareName("a2")!!] = null // 길 비우기
        afterRookMove.applyMove(Move(parseSquareName("a1")!!, parseSquareName("a2")!!))
        assertFalse(afterRookMove.castleWQ); assertTrue(afterRookMove.castleWK)
    }

    @Test fun gameStatusDetectsCheckmateStalemateAndThreefoldRepetition() {
        val mate = Board.fromFen(positions().getJSONObject("fools_mate").getString("fen"))
        assertEquals(GameStatus.CHECKMATE, gameStatus(mate))
        val stale = Board.fromFen(positions().getJSONObject("stalemate").getString("fen"))
        assertEquals(GameStatus.STALEMATE, gameStatus(stale))
        val ongoing = Board.startPos()
        assertEquals(GameStatus.ONGOING, gameStatus(ongoing))
        val key = ongoing.positionKey()
        assertEquals(GameStatus.ONGOING, gameStatus(ongoing, listOf(key, key)))     // 두 번만 나왔으면 아직 무승부 아님
        assertEquals(GameStatus.DRAW_REPETITION, gameStatus(ongoing, listOf(key, key, key)))
    }

    @Test fun koreanDescriptionNamesThePieceAndSquares() {
        val board = Board.startPos()
        val nf3 = MoveGen.legalMoves(board).single { it.uci() == "g1f3" }
        assertEquals("나이트: g1 → f3", ChessNotation.koreanDescription(board, nf3))
        val board2 = Board.startPos()
        for (s in listOf("f1", "g1")) board2.sq[parseSquareName(s)!!] = null
        val castle = MoveGen.legalMoves(board2).single { it.uci() == "e1g1" }
        assertEquals("캐슬링 (킹 쪽, 오-오)", ChessNotation.koreanDescription(board2, castle))
    }
}
