package com.selfcheck.app

/**
 * 최선 수 찾기: 미니맥스(네가맥스) + 알파베타 가지치기 + 반복 심화(iterative deepening) +
 * 체크 상태를 살피는 퀴어슨스 탐색(잡는 수만 끝까지 더 봐서 "직전에 멈춰서 손해"를 줄임).
 *
 * 평가 함수(말 점수 + 기물별 "어디 있으면 좋은지" 표)는 상식적인 체스 원칙(중앙 장악·기물 전개·
 * 킹 안전·폰 전진)을 손으로 옮겨 적은 것일 뿐, "정답"이 있는 게 아니라서 외부 기준과 맞춰 볼 수 없습니다.
 * 대신 **탐색 자체의 정확성**(체크메이트를 정확히 찾는지, 공짜 기물을 잡는지, 알파베타가 완전탐색과
 * 같은 값을 내는지)은 직접 구성한 전술 문제와 Stockfish(실제 설치된 외부 엔진)로 확인합니다.
 *
 * 세게 두는 "최강 AI"는 아닙니다 — 깊이·시간에 따라 캐주얼한 수준부터 제법 날카로운 수준까지입니다.
 */
object ChessEngine {
    private const val MATE_SCORE = 1_000_000
    private const val INF = 10_000_000

    private object TimeUp : RuntimeException() { private fun readResolve(): Any = TimeUp; override fun fillInStackTrace(): Throwable = this }

    data class SearchResult(val move: Move?, val scoreCp: Int, val depth: Int, val mateIn: Int?, val pv: List<Move>, val nodes: Long)

    fun pieceValue(t: PieceType): Int = when (t) {
        PieceType.PAWN -> 100; PieceType.KNIGHT -> 320; PieceType.BISHOP -> 330; PieceType.ROOK -> 500; PieceType.QUEEN -> 900; PieceType.KING -> 0
    }

    // 기물별 "어디 있으면 좋은지" 표 — 흰 기준(인덱스 0=a1 ... 63=h8), 검은 쪽은 랭크를 뒤집어서 씀.
    private val PAWN_PST = intArrayOf(
        0, 0, 0, 0, 0, 0, 0, 0,
        5, 10, 10, -20, -20, 10, 10, 5,
        5, -5, -10, 0, 0, -10, -5, 5,
        0, 0, 0, 20, 20, 0, 0, 0,
        5, 5, 10, 25, 25, 10, 5, 5,
        10, 10, 20, 30, 30, 20, 10, 10,
        50, 50, 50, 50, 50, 50, 50, 50,
        0, 0, 0, 0, 0, 0, 0, 0,
    )
    private val KNIGHT_PST = intArrayOf(
        -50, -40, -30, -30, -30, -30, -40, -50,
        -40, -20, 0, 5, 5, 0, -20, -40,
        -30, 5, 10, 15, 15, 10, 5, -30,
        -30, 0, 15, 20, 20, 15, 0, -30,
        -30, 5, 15, 20, 20, 15, 5, -30,
        -30, 0, 10, 15, 15, 10, 0, -30,
        -40, -20, 0, 0, 0, 0, -20, -40,
        -50, -40, -30, -30, -30, -30, -40, -50,
    )
    private val BISHOP_PST = intArrayOf(
        -20, -10, -10, -10, -10, -10, -10, -20,
        -10, 5, 0, 0, 0, 0, 5, -10,
        -10, 10, 10, 10, 10, 10, 10, -10,
        -10, 0, 10, 10, 10, 10, 0, -10,
        -10, 5, 5, 10, 10, 5, 5, -10,
        -10, 0, 5, 10, 10, 5, 0, -10,
        -10, 0, 0, 0, 0, 0, 0, -10,
        -20, -10, -10, -10, -10, -10, -10, -20,
    )
    private val ROOK_PST = intArrayOf(
        0, 0, 0, 5, 5, 0, 0, 0,
        -5, 0, 0, 0, 0, 0, 0, -5,
        -5, 0, 0, 0, 0, 0, 0, -5,
        -5, 0, 0, 0, 0, 0, 0, -5,
        -5, 0, 0, 0, 0, 0, 0, -5,
        -5, 0, 0, 0, 0, 0, 0, -5,
        5, 10, 10, 10, 10, 10, 10, 5,
        0, 0, 0, 0, 0, 0, 0, 0,
    )
    private val QUEEN_PST = intArrayOf(
        -20, -10, -10, -5, -5, -10, -10, -20,
        -10, 0, 5, 0, 0, 0, 0, -10,
        -10, 5, 5, 5, 5, 5, 0, -10,
        0, 0, 5, 5, 5, 5, 0, -5,
        -5, 0, 5, 5, 5, 5, 0, -5,
        -10, 0, 5, 5, 5, 5, 0, -10,
        -10, 0, 0, 0, 0, 0, 0, -10,
        -20, -10, -10, -5, -5, -10, -10, -20,
    )
    private val KING_PST_MIDDLE = intArrayOf(
        20, 30, 10, 0, 0, 10, 30, 20,
        20, 20, 0, 0, 0, 0, 20, 20,
        -10, -20, -20, -20, -20, -20, -20, -10,
        -20, -30, -30, -40, -40, -30, -30, -20,
        -30, -40, -40, -50, -50, -40, -40, -30,
        -30, -40, -40, -50, -50, -40, -40, -30,
        -30, -40, -40, -50, -50, -40, -40, -30,
        -30, -40, -40, -50, -50, -40, -40, -30,
    )
    private val KING_PST_END = intArrayOf(
        -50, -30, -30, -30, -30, -30, -30, -50,
        -30, -30, 0, 0, 0, 0, -30, -30,
        -30, -10, 20, 30, 30, 20, -10, -30,
        -30, -10, 30, 40, 40, 30, -10, -30,
        -30, -10, 30, 40, 40, 30, -10, -30,
        -30, -10, 20, 30, 30, 20, -10, -30,
        -30, -20, -10, 0, 0, -10, -20, -30,
        -50, -40, -30, -20, -20, -30, -40, -50,
    )

    private fun pstOf(t: PieceType, endgame: Boolean) = when (t) {
        PieceType.PAWN -> PAWN_PST; PieceType.KNIGHT -> KNIGHT_PST; PieceType.BISHOP -> BISHOP_PST
        PieceType.ROOK -> ROOK_PST; PieceType.QUEEN -> QUEEN_PST; PieceType.KING -> if (endgame) KING_PST_END else KING_PST_MIDDLE
    }

    /** 흰 기준 칸 인덱스를 PST 배열 인덱스로 (표는 "위가 8랭크" 순서로 적었으니 랭크를 뒤집어 읽음), 검은 쪽은 자기 쪽에서 본 대칭 칸을 씀 */
    private fun pstIndex(sq: Int, side: Side): Int {
        val f = fileOf(sq); val r = rankOf(sq)
        val viewRank = if (side == Side.WHITE) 7 - r else r
        return viewRank * 8 + f
    }

    /** 지금 보드를 **차례인 쪽 기준**으로 평가 (양수=차례인 쪽이 유리). 기물 수가 적을수록 킹 안전 표 대신 "킹을 중앙으로" 표를 씀 */
    fun evaluate(b: Board): Int {
        var whiteMaterial = 0; var blackMaterial = 0
        var nonPawnPieces = 0
        for (p in b.sq) if (p != null && p.type != PieceType.PAWN && p.type != PieceType.KING) nonPawnPieces++
        val endgame = nonPawnPieces <= 6
        var score = 0
        for (sqIdx in 0 until 64) {
            val p = b.sq[sqIdx] ?: continue
            val value = pieceValue(p.type) + pstOf(p.type, endgame)[pstIndex(sqIdx, p.side)]
            if (p.side == Side.WHITE) { whiteMaterial += pieceValue(p.type); score += value } else { blackMaterial += pieceValue(p.type); score -= value }
        }
        return if (b.sideToMove == Side.WHITE) score else -score
    }

    private fun isCaptureOrPromotion(b: Board, m: Move): Boolean = b.sq[m.to] != null || m.promotion != null || (b.sq[m.from]?.type == PieceType.PAWN && m.to == b.epSquare)

    private fun moveOrderScore(b: Board, m: Move): Int {
        var s = 0
        val victim = b.sq[m.to]
        if (victim != null) s += 1000 + 10 * pieceValue(victim.type) - pieceValue(b.sq[m.from]!!.type)
        if (m.promotion != null) s += 900 + pieceValue(m.promotion)
        return s
    }

    private fun ordered(b: Board, moves: List<Move>): List<Move> = moves.sortedByDescending { moveOrderScore(b, it) }

    private fun checkTime(deadline: Long) { if (System.currentTimeMillis() >= deadline) throw TimeUp }

    private var nodeCount = 0L

    /**
     * pvOut: 호출한 쪽이 "이어지는 변화"를 알고 싶을 때만 넘김(비어 있지 않은 리스트를 넘기면 그 안에 채움).
     * 체크를 당하고 있으면 잡는 수만 보면 안 되고(도망칠 다른 수가 더 나을 수 있어서) 모든 수를 봅니다 —
     * 이 가지에서 외통이 나면(도망칠 수가 없으면) 그대로 돌려주므로, 짧은 외통이 메인 탐색 깊이 전에
     * 여기서 끝나는 경우에도 점수는 정확합니다. (이 가지에서도 pv 를 안 채우면 메인 탐색이 돌려주는
     * "변화"가 중간에 끊기는 버그가 생겨서 — 처음엔 그렇게 만들었다가 외통 변화 길이를 확인하는
     * 시험에서 끊긴 걸 발견하고 고쳤습니다.)
     */
    private fun quiescence(b: Board, alpha0: Int, beta: Int, ply: Int, deadline: Long, pvOut: MutableList<Move>? = null): Int {
        checkTime(deadline); nodeCount++
        var alpha = alpha0
        val inCheck = MoveGen.inCheck(b)
        if (inCheck) {
            val evasions = MoveGen.legalMoves(b)
            if (evasions.isEmpty()) return -(MATE_SCORE - ply)
            for (m in ordered(b, evasions)) {
                val c = b.clone(); c.applyMove(m)
                val childPv = if (pvOut != null) ArrayList<Move>() else null
                val score = -quiescence(c, -beta, -alpha, ply + 1, deadline, childPv)
                if (score > alpha) { alpha = score; if (pvOut != null) { pvOut.clear(); pvOut.add(m); childPv?.let { pvOut.addAll(it) } } }
                if (alpha >= beta) return beta
            }
            return alpha
        }
        val standPat = evaluate(b)
        if (standPat >= beta) return beta
        if (standPat > alpha) alpha = standPat
        val caps = ordered(b, MoveGen.legalMoves(b).filter { isCaptureOrPromotion(b, it) })
        for (m in caps) {
            val c = b.clone(); c.applyMove(m)
            val childPv = if (pvOut != null) ArrayList<Move>() else null
            val score = -quiescence(c, -beta, -alpha, ply + 1, deadline, childPv)
            if (score > alpha) { alpha = score; if (pvOut != null) { pvOut.clear(); pvOut.add(m); childPv?.let { pvOut.addAll(it) } } }
            if (alpha >= beta) return beta
        }
        return alpha
    }

    private fun negamax(b: Board, depth: Int, alpha0: Int, beta: Int, ply: Int, deadline: Long, pvOut: MutableList<Move>?): Int {
        checkTime(deadline); nodeCount++
        var alpha = alpha0
        val moves = MoveGen.legalMoves(b)
        if (moves.isEmpty()) return if (MoveGen.inCheck(b)) -(MATE_SCORE - ply) else 0
        if (depth <= 0) return quiescence(b, alpha, beta, ply, deadline, pvOut)
        var best = -INF
        for (m in ordered(b, moves)) {
            val c = b.clone(); c.applyMove(m)
            val childPv = if (pvOut != null) ArrayList<Move>() else null
            val score = -negamax(c, depth - 1, -beta, -alpha, ply + 1, deadline, childPv)
            if (score > best) {
                best = score
                if (pvOut != null) { pvOut.clear(); pvOut.add(m); childPv?.let { pvOut.addAll(it) } }
            }
            if (best > alpha) alpha = best
            if (alpha >= beta) break
        }
        return best
    }

    /**
     * 최선 수를 찾습니다. maxDepth 또는 timeBudgetMs 중 먼저 닿는 것까지 반복 심화로 깊이를 늘려 가며 찾고,
     * 시간이 다 되면 "완전히 끝낸 마지막 깊이"의 결과를 돌려줍니다(끝내지 못한 깊이의 값은 쓰지 않음).
     * legalMoves 가 비어 있으면(체크메이트·스테일메이트) move=null 을 돌려줍니다.
     */
    fun bestMove(board: Board, maxDepth: Int = 6, timeBudgetMs: Long = 1500): SearchResult {
        val rootMoves = MoveGen.legalMoves(board)
        if (rootMoves.isEmpty()) return SearchResult(null, if (MoveGen.inCheck(board)) -MATE_SCORE else 0, 0, null, emptyList(), 0)
        val deadline = System.currentTimeMillis() + timeBudgetMs
        nodeCount = 0
        var lastGood: SearchResult? = null
        var depth = 1
        while (depth <= maxDepth) {
            val pv = ArrayList<Move>()
            val score = try { negamax(board, depth, -INF, INF, 0, deadline, pv) } catch (e: RuntimeException) { if (e === TimeUp) break else throw e }
            val mateIn = mateDistance(score)
            lastGood = SearchResult(pv.firstOrNull() ?: rootMoves.first(), score, depth, mateIn, pv, nodeCount)
            if (mateIn != null) break // 확실한 외통이 보이면 더 깊이 볼 필요 없음
            depth++
        }
        return lastGood ?: SearchResult(rootMoves.first(), 0, 0, null, listOf(rootMoves.first()), nodeCount)
    }

    /** score 가 "외통까지 N수"로 해석될 때 N (내 쪽이 외통을 거는 수면 양수), 아니면 null */
    private fun mateDistance(score: Int): Int? {
        if (score > MATE_SCORE - 1000) { val pliesToMate = MATE_SCORE - score; return (pliesToMate + 1) / 2 }
        if (score < -(MATE_SCORE - 1000)) { val pliesToMate = MATE_SCORE + score; return -((pliesToMate + 1) / 2) }
        return null
    }
}
