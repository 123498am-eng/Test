package com.selfcheck.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * 탐색(최선 수 찾기) 시험.
 * - 체크메이트까지 보는지: Stockfish(실제 설치된 외부 엔진, /usr/games/stockfish)로 "실제로 찾은" 짧은 외통
 *   포지션(`android/tools/testdata/gen_chess_mates.py`)에서, 우리 탐색이 같은 외통 수를 보는지.
 * - 공짜 기물을 챙기는지: 직접 구성한(되잡을 수 없음을 python-chess 로 확인한) 위치에서.
 * - 평가 함수의 좌우/흑백 대칭.
 * - 평범한 위치에서 분명한 손해(기물을 그냥 주는 수)를 두지 않는지: Stockfish 로 수를 두기 전후 평가를 비교.
 * 평가 함수 자체(기물별 점수표)는 "정답"이 있는 게 아니라서 대조하지 않습니다 — 탐색의 정확성만 확인합니다.
 */
class ChessSearchTest {
    private val dir = "src/test/resources/chess"
    private fun json(name: String) = JSONObject(File("$dir/$name").readText())
    private fun positions() = json("chess_positions.json").getJSONObject("positions")

    // ---------------------------------------------------------------- 외통 찾기
    @Test fun bestMoveFindsStockfishVerifiedForcedMates() {
        val mates = json("chess_mates.json")
        for (key in mates.keys()) {
            val m = mates.getJSONObject(key)
            val mateIn = m.getInt("mate_in")
            val board = Board.fromFen(m.getString("fen"))
            val result = ChessEngine.bestMove(board, maxDepth = mateIn * 2 + 3, timeBudgetMs = 10_000)
            assertEquals(key, mateIn, result.mateIn)
            assertEquals("$key PV 길이(플라이 수)", mateIn * 2 - 1, result.pv.size)
            var b = board
            for (mv in result.pv) { val c = b.clone(); c.applyMove(mv); b = c }
            assertTrue("$key PV=${result.pv.map { it.uci() }} 가 체크메이트로 안 끝남 (fen=${b.fen()})", MoveGen.isCheckmate(b))
        }
    }

    // ---------------------------------------------------------------- 공짜 기물
    @Test fun bestMoveTakesUndefendedFreePiece() {
        val board = Board.fromFen(positions().getJSONObject("hanging_knight").getString("fen"))
        val result = ChessEngine.bestMove(board, maxDepth = 4, timeBudgetMs = 2000)
        assertEquals("d4d7", result.move?.uci())
    }

    // ---------------------------------------------------------------- 평가 대칭성
    private fun mirrorColors(b: Board): Board {
        val m = Board.empty()
        for (i in 0 until 64) { val p = b.sq[i] ?: continue; m.sq[squareOf(fileOf(i), 7 - rankOf(i))] = Piece(p.type, p.side.opposite()) }
        m.sideToMove = b.sideToMove.opposite()
        m.castleWK = b.castleBK; m.castleWQ = b.castleBQ; m.castleBK = b.castleWK; m.castleBQ = b.castleWQ
        m.epSquare = b.epSquare?.let { squareOf(fileOf(it), 7 - rankOf(it)) }
        return m
    }

    @Test fun evaluateIsSymmetricUnderColorAndRankMirror() {
        for (key in listOf("start", "ruy_lopez_castled", "sicilian_najdorf", "hanging_knight", "both_sides_castled")) {
            val board = Board.fromFen(positions().getJSONObject(key).getString("fen"))
            assertEquals(key, ChessEngine.evaluate(board), ChessEngine.evaluate(mirrorColors(board)))
        }
    }

    @Test fun bestMoveReturnsNullMoveAtCheckmateOrStalemate() {
        val mate = Board.fromFen(json("chess_positions.json").getJSONObject("positions").getJSONObject("fools_mate").getString("fen"))
        assertEquals(null, ChessEngine.bestMove(mate).move)
        val stale = Board.fromFen(json("chess_positions.json").getJSONObject("positions").getJSONObject("stalemate").getString("fen"))
        assertEquals(null, ChessEngine.bestMove(stale).move)
    }

    @Test fun evaluateFavorsTheSideWithExtraMaterial() {
        val base = Board.empty()
        base.sq[squareOf(4, 0)] = Piece(PieceType.KING, Side.WHITE); base.sq[squareOf(4, 7)] = Piece(PieceType.KING, Side.BLACK)
        base.sideToMove = Side.WHITE
        val up = base.clone(); up.sq[squareOf(0, 0)] = Piece(PieceType.QUEEN, Side.WHITE)
        assertTrue(ChessEngine.evaluate(up) > ChessEngine.evaluate(base) + 800)
    }

    // ---------------------------------------------------------------- Stockfish 와 "명백한 손해" 비교
    private class StockfishProc {
        private val proc = ProcessBuilder("/usr/games/stockfish").redirectErrorStream(true).start()
        private val out = OutputStreamWriter(proc.outputStream)
        private val reader = BufferedReader(InputStreamReader(proc.inputStream))
        init { send("uci"); waitFor("uciok"); send("setoption name Threads value 1"); send("isready"); waitFor("readyok") }
        private fun send(s: String) { out.write(s + "\n"); out.flush() }
        private fun waitFor(token: String): String { while (true) { val l = reader.readLine() ?: return ""; if (l.contains(token)) return l } }
        /** fen 포지션을 depth 까지 분석해, "지금 차례인 쪽" 기준 센티폰 점수로 (외통이면 아주 큰 값으로 바꿔서) */
        fun eval(fen: String, depth: Int): Int {
            send("position fen $fen"); send("go depth $depth")
            var cp: Int? = null; var mate: Int? = null
            while (true) {
                val l = reader.readLine() ?: break
                if (l.startsWith("info") && l.contains(" score ")) {
                    val parts = l.trim().split(Regex("\\s+"))
                    val si = parts.indexOf("score")
                    if (si >= 0 && si + 2 < parts.size) { if (parts[si + 1] == "cp") cp = parts[si + 2].toIntOrNull() else if (parts[si + 1] == "mate") mate = parts[si + 2].toIntOrNull() }
                }
                if (l.startsWith("bestmove")) break
            }
            return mate?.let { if (it > 0) 100_000 - it * 100 else -100_000 - it * 100 } ?: cp ?: 0
        }
        fun close() { runCatching { send("quit") }; proc.waitFor(); }
    }

    @Test fun bestMoveDoesNotHangMaterialInQuietPositions() {
        assumeTrue("stockfish 가 없는 컴퓨터에서는 건너뜀", File("/usr/games/stockfish").exists())
        val sf = StockfishProc()
        try {
            for (key in listOf("start", "ruy_lopez_castled", "sicilian_najdorf", "both_sides_castled")) {
                val fen = positions().getJSONObject(key).getString("fen")
                val board = Board.fromFen(fen)
                val before = sf.eval(fen, 14)
                val mine = ChessEngine.bestMove(board, maxDepth = 5, timeBudgetMs = 2000).move!!
                val after = board.clone(); after.applyMove(mine)
                val afterFromSameSide = -sf.eval(after.fen(), 14) // 둔 뒤엔 상대 차례이므로 부호를 뒤집어 "둔 쪽" 기준으로
                assertTrue("$key: 둔 수 ${mine.uci()} 가 직전($before)보다 많이 나빠짐($afterFromSameSide)", afterFromSameSide >= before - 150)
            }
        } finally { sf.close() }
    }
}
