package com.selfcheck.app

import kotlin.math.abs

/**
 * 체스 수 하나 (출발 칸 → 도착 칸, 승진 기물 있으면 지정).
 * 캐슬링·앙파상은 따로 표시하지 않고 [applyMove] 가 보드 상태를 보고 그때그때 판단합니다
 * (킹이 2칸 움직이면 캐슬링, 폰이 대각선으로 빈 칸·앙파상 칸에 가면 앙파상 — 자료형에 불필요한 깃발을 두지 않아
 * "따로 든 정보가 실제 보드와 어긋나는" 종류의 버그를 원천적으로 없앱니다).
 */
data class Move(val from: Int, val to: Int, val promotion: PieceType? = null) {
    /** UCI 긴 대수 표기법: e2e4, e7e8q 처럼 */
    fun uci(): String = squareName(from) + squareName(to) + (promotion?.let { promoLetter(it) } ?: "")

    companion object {
        private fun promoLetter(t: PieceType) = when (t) { PieceType.QUEEN -> "q"; PieceType.ROOK -> "r"; PieceType.BISHOP -> "b"; PieceType.KNIGHT -> "n"; else -> "" }

        /** "e2e4"/"e7e8q" 같은 UCI 문자열을 Move 로. 형식이 아니면 null (합법인지는 검사 안 함) */
        fun fromUci(s: String): Move? {
            if (s.length < 4) return null
            val from = parseSquareName(s.substring(0, 2)) ?: return null
            val to = parseSquareName(s.substring(2, 4)) ?: return null
            val promo = if (s.length >= 5) when (s[4].lowercaseChar()) {
                'q' -> PieceType.QUEEN; 'r' -> PieceType.ROOK; 'b' -> PieceType.BISHOP; 'n' -> PieceType.KNIGHT; else -> return null
            } else null
            return Move(from, to, promo)
        }
    }
}

object MoveGen {
    // (파일 변화, 랭크 변화) 쌍으로 방향을 다뤄서, 보드 가장자리에서 반대쪽으로 "넘어가는" 흔한 버그를 막습니다.
    internal val KNIGHT_OFFSETS = listOf(1 to 2, 2 to 1, 2 to -1, 1 to -2, -1 to -2, -2 to -1, -2 to 1, -1 to 2)
    internal val KING_OFFSETS = listOf(1 to 0, 1 to 1, 0 to 1, -1 to 1, -1 to 0, -1 to -1, 0 to -1, 1 to -1)
    internal val BISHOP_DIRS = listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)
    internal val ROOK_DIRS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

    fun kingSquare(b: Board, side: Side): Int? {
        for (i in 0 until 64) { val p = b.sq[i]; if (p != null && p.type == PieceType.KING && p.side == side) return i }
        return null
    }

    /** bySide 의 기물 중 하나라도 target 칸을 공격하고 있으면 true (기물이 실제로 거기 있는지는 상관없이 "공격 범위"만) */
    fun isSquareAttacked(b: Board, target: Int, bySide: Side): Boolean {
        val tf = fileOf(target); val tr = rankOf(target)
        for ((df, dr) in KNIGHT_OFFSETS) { val f = tf + df; val r = tr + dr; if (onBoard(f, r)) { val p = b.sq[squareOf(f, r)]; if (p != null && p.side == bySide && p.type == PieceType.KNIGHT) return true } }
        for ((df, dr) in KING_OFFSETS) { val f = tf + df; val r = tr + dr; if (onBoard(f, r)) { val p = b.sq[squareOf(f, r)]; if (p != null && p.side == bySide && p.type == PieceType.KING) return true } }
        for ((df, dr) in BISHOP_DIRS) {
            var f = tf + df; var r = tr + dr
            while (onBoard(f, r)) { val p = b.sq[squareOf(f, r)]; if (p != null) { if (p.side == bySide && (p.type == PieceType.BISHOP || p.type == PieceType.QUEEN)) return true; break }; f += df; r += dr }
        }
        for ((df, dr) in ROOK_DIRS) {
            var f = tf + df; var r = tr + dr
            while (onBoard(f, r)) { val p = b.sq[squareOf(f, r)]; if (p != null) { if (p.side == bySide && (p.type == PieceType.ROOK || p.type == PieceType.QUEEN)) return true; break }; f += df; r += dr }
        }
        // 폰: bySide 가 WHITE 라면 공격하는 흰 폰은 target 보다 한 랭크 아래(대각선)에 있음, BLACK 이면 한 랭크 위
        val pr = tr + if (bySide == Side.WHITE) -1 else 1
        for (df in intArrayOf(-1, 1)) { val f = tf + df; if (onBoard(f, pr)) { val p = b.sq[squareOf(f, pr)]; if (p != null && p.side == bySide && p.type == PieceType.PAWN) return true } }
        return false
    }

    fun inCheck(b: Board, side: Side = b.sideToMove): Boolean {
        val k = kingSquare(b, side) ?: return false
        return isSquareAttacked(b, k, side.opposite())
    }

    /** 체크·핀 등은 보지 않고 기물이 움직이는 규칙만 따른 수 (자기 킹이 체크에 노출돼도 포함됨) */
    fun pseudoMoves(b: Board): List<Move> {
        val side = b.sideToMove
        val out = ArrayList<Move>(48)
        for (from in 0 until 64) {
            val p = b.sq[from] ?: continue
            if (p.side != side) continue
            val f = fileOf(from); val r = rankOf(from)
            when (p.type) {
                PieceType.PAWN -> pawnMoves(b, from, f, r, side, out)
                PieceType.KNIGHT -> jumpMoves(b, from, f, r, side, KNIGHT_OFFSETS, out)
                PieceType.KING -> { jumpMoves(b, from, f, r, side, KING_OFFSETS, out); castleMoves(b, from, side, out) }
                PieceType.BISHOP -> slideMoves(b, from, f, r, side, BISHOP_DIRS, out)
                PieceType.ROOK -> slideMoves(b, from, f, r, side, ROOK_DIRS, out)
                PieceType.QUEEN -> { slideMoves(b, from, f, r, side, BISHOP_DIRS, out); slideMoves(b, from, f, r, side, ROOK_DIRS, out) }
            }
        }
        return out
    }

    private fun jumpMoves(b: Board, from: Int, f: Int, r: Int, side: Side, offsets: List<Pair<Int, Int>>, out: MutableList<Move>) {
        for ((df, dr) in offsets) {
            val nf = f + df; val nr = r + dr
            if (!onBoard(nf, nr)) continue
            val to = squareOf(nf, nr); val occ = b.sq[to]
            if (occ == null || occ.side != side) out += Move(from, to)
        }
    }

    private fun slideMoves(b: Board, from: Int, f: Int, r: Int, side: Side, dirs: List<Pair<Int, Int>>, out: MutableList<Move>) {
        for ((df, dr) in dirs) {
            var nf = f + df; var nr = r + dr
            while (onBoard(nf, nr)) {
                val to = squareOf(nf, nr); val occ = b.sq[to]
                if (occ == null) { out += Move(from, to) } else { if (occ.side != side) out += Move(from, to); break }
                nf += df; nr += dr
            }
        }
    }

    private fun pawnMoves(b: Board, from: Int, f: Int, r: Int, side: Side, out: MutableList<Move>) {
        val dir = if (side == Side.WHITE) 1 else -1
        val startRank = if (side == Side.WHITE) 1 else 6
        val promoRank = if (side == Side.WHITE) 7 else 0
        fun addForward(to: Int) { if (rankOf(to) == promoRank) PROMO_TYPES.forEach { out += Move(from, to, it) } else out += Move(from, to) }
        fun addCapture(to: Int) { if (rankOf(to) == promoRank) PROMO_TYPES.forEach { out += Move(from, to, it) } else out += Move(from, to) }
        // 한 칸 전진
        if (onBoard(f, r + dir)) {
            val one = squareOf(f, r + dir)
            if (b.sq[one] == null) {
                addForward(one)
                // 두 칸 전진 (시작 줄에서만, 중간 칸도 비어 있어야)
                if (r == startRank) { val two = squareOf(f, r + 2 * dir); if (b.sq[two] == null) out += Move(from, two) }
            }
        }
        // 대각선 포획 (+앙파상)
        for (df in intArrayOf(-1, 1)) {
            val nf = f + df; val nr = r + dir
            if (!onBoard(nf, nr)) continue
            val to = squareOf(nf, nr); val occ = b.sq[to]
            if (occ != null && occ.side != side) addCapture(to)
            else if (to == b.epSquare) out += Move(from, to)
        }
    }

    private fun castleMoves(b: Board, kingSq: Int, side: Side, out: MutableList<Move>) {
        val opp = side.opposite()
        val rank = if (side == Side.WHITE) 0 else 7
        val homeKing = squareOf(4, rank)
        if (kingSq != homeKing) return // 킹이 홈 칸에 없으면(이미 옮겼으면) 권리 플래그와 무관하게 캐슬링 불가
        val canK = if (side == Side.WHITE) b.castleWK else b.castleBK
        val canQ = if (side == Side.WHITE) b.castleWQ else b.castleBQ
        if (canK && b.sq[squareOf(5, rank)] == null && b.sq[squareOf(6, rank)] == null &&
            b.sq[squareOf(7, rank)]?.let { it.type == PieceType.ROOK && it.side == side } == true
        ) {
            if (!isSquareAttacked(b, homeKing, opp) && !isSquareAttacked(b, squareOf(5, rank), opp) && !isSquareAttacked(b, squareOf(6, rank), opp)) out += Move(kingSq, squareOf(6, rank))
        }
        if (canQ && b.sq[squareOf(1, rank)] == null && b.sq[squareOf(2, rank)] == null && b.sq[squareOf(3, rank)] == null &&
            b.sq[squareOf(0, rank)]?.let { it.type == PieceType.ROOK && it.side == side } == true
        ) {
            if (!isSquareAttacked(b, homeKing, opp) && !isSquareAttacked(b, squareOf(3, rank), opp) && !isSquareAttacked(b, squareOf(2, rank), opp)) out += Move(kingSq, squareOf(2, rank))
        }
    }

    /** 자기 킹이 체크에 노출되는 수는 뺀, 실제로 둘 수 있는 수 */
    fun legalMoves(b: Board): List<Move> {
        val side = b.sideToMove
        return pseudoMoves(b).filter { m -> val c = b.clone(); c.applyMove(m); !inCheck(c, side) }
    }

    fun isCheckmate(b: Board): Boolean = inCheck(b) && legalMoves(b).isEmpty()
    fun isStalemate(b: Board): Boolean = !inCheck(b) && legalMoves(b).isEmpty()

    /**
     * 대표적인 "이길 수 없는" 조합만 봅니다 (킹만 / 킹+마이너 기물 하나씩).
     * 다루지 않는 것: 서로 같은 색 칸 비숍 하나씩만 남는 경우도 이론상 무승부지만 넣지 않았습니다.
     */
    fun isInsufficientMaterial(b: Board): Boolean {
        val pieces = b.sq.filterNotNull()
        if (pieces.any { it.type == PieceType.QUEEN || it.type == PieceType.ROOK || it.type == PieceType.PAWN }) return false
        val minors = pieces.count { it.type == PieceType.KNIGHT || it.type == PieceType.BISHOP }
        return minors <= 1
    }
}

private val PROMO_TYPES = listOf(PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT)

/** move 를 이 보드에 실제로 적용합니다 (캐슬링·앙파상·승진·캐슬링 권리·앙파상 칸·수 시계까지 전부 갱신). */
fun Board.applyMove(m: Move) {
    val moving = sq[m.from] ?: throw IllegalStateException("${squareName(m.from)} 에 기물이 없어요")
    val captured = sq[m.to]
    val isPawn = moving.type == PieceType.PAWN
    val isKing = moving.type == PieceType.KING

    // 앙파상 포획: 폰이 대각선으로 "앙파상 칸"(빈 칸)에 갈 때 — 지나간 폰을 치움
    if (isPawn && m.to == epSquare && fileOf(m.from) != fileOf(m.to)) {
        sq[squareOf(fileOf(m.to), rankOf(m.from))] = null
    }
    // 캐슬링: 킹이 파일로 2칸 이동하면 해당 룩도 옮김
    if (isKing && abs(fileOf(m.to) - fileOf(m.from)) == 2) {
        val r = rankOf(m.from)
        if (fileOf(m.to) == 6) { sq[squareOf(5, r)] = sq[squareOf(7, r)]; sq[squareOf(7, r)] = null } else { sq[squareOf(3, r)] = sq[squareOf(0, r)]; sq[squareOf(0, r)] = null }
    }
    val newEp = if (isPawn && abs(rankOf(m.to) - rankOf(m.from)) == 2) squareOf(fileOf(m.from), (rankOf(m.from) + rankOf(m.to)) / 2) else null

    sq[m.to] = if (m.promotion != null) Piece(m.promotion, moving.side) else moving
    sq[m.from] = null

    if (isKing) { if (moving.side == Side.WHITE) { castleWK = false; castleWQ = false } else { castleBK = false; castleBQ = false } }
    if (m.from == 0 || m.to == 0) castleWQ = false
    if (m.from == 7 || m.to == 7) castleWK = false
    if (m.from == 56 || m.to == 56) castleBQ = false
    if (m.from == 63 || m.to == 63) castleBK = false

    epSquare = newEp
    halfmoveClock = if (isPawn || captured != null) 0 else halfmoveClock + 1
    if (sideToMove == Side.BLACK) fullmoveNumber++
    sideToMove = sideToMove.opposite()
}

enum class GameStatus { ONGOING, CHECKMATE, STALEMATE, DRAW_INSUFFICIENT_MATERIAL, DRAW_50_MOVE, DRAW_REPETITION }

/** positionHistory: 지금까지 실제로 둔 수마다의 [Board.positionKey] 기록 (탐색이 아니라 "실제 게임"에서만 의미 있음) */
fun gameStatus(b: Board, positionHistory: List<String> = emptyList()): GameStatus {
    if (MoveGen.legalMoves(b).isEmpty()) return if (MoveGen.inCheck(b)) GameStatus.CHECKMATE else GameStatus.STALEMATE
    if (MoveGen.isInsufficientMaterial(b)) return GameStatus.DRAW_INSUFFICIENT_MATERIAL
    if (b.halfmoveClock >= 100) return GameStatus.DRAW_50_MOVE
    if (positionHistory.count { it == b.positionKey() } >= 3) return GameStatus.DRAW_REPETITION
    return GameStatus.ONGOING
}
