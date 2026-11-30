package com.selfcheck.app

/** 기보 표기 (SAN) 와 한국어 설명 만들기 */
object ChessNotation {
    fun pieceNameKo(t: PieceType): String = when (t) {
        PieceType.PAWN -> "폰"; PieceType.KNIGHT -> "나이트"; PieceType.BISHOP -> "비숍"
        PieceType.ROOK -> "룩"; PieceType.QUEEN -> "퀸"; PieceType.KING -> "킹"
    }

    fun sideNameKo(s: Side): String = if (s == Side.WHITE) "흰색" else "검은색"

    private fun pieceLetterSan(t: PieceType): String = when (t) {
        PieceType.KNIGHT -> "N"; PieceType.BISHOP -> "B"; PieceType.ROOK -> "R"; PieceType.QUEEN -> "Q"; PieceType.KING -> "K"; PieceType.PAWN -> ""
    }

    /** 표준 대수 기보(SAN). legal 은 지금 보드에서 둘 수 있는 모든 수(중의성 판단·체크메이트 판정에 씀) */
    fun san(board: Board, move: Move, legal: List<Move> = MoveGen.legalMoves(board)): String {
        val moving = board.sq[move.from] ?: throw IllegalArgumentException("${squareName(move.from)} 에 기물이 없어요")
        val isCastleK = moving.type == PieceType.KING && move.to - move.from == 2
        val isCastleQ = moving.type == PieceType.KING && move.from - move.to == 2
        val base = when {
            isCastleK -> "O-O"
            isCastleQ -> "O-O-O"
            moving.type == PieceType.PAWN -> {
                val isCapture = board.sq[move.to] != null || move.to == board.epSquare
                val head = if (isCapture) "${'a' + fileOf(move.from)}x" else ""
                val promo = move.promotion?.let { "=${pieceLetterSan(it)}" } ?: ""
                head + squareName(move.to) + promo
            }
            else -> {
                val sameTypeSameDest = legal.filter { it.to == move.to && it != move && board.sq[it.from]?.type == moving.type && board.sq[it.from]?.side == moving.side }
                val disambiguator = if (sameTypeSameDest.isEmpty()) "" else {
                    val sameFile = sameTypeSameDest.any { fileOf(it.from) == fileOf(move.from) }
                    val sameRank = sameTypeSameDest.any { rankOf(it.from) == rankOf(move.from) }
                    when {
                        !sameFile -> "${'a' + fileOf(move.from)}"
                        !sameRank -> "${rankOf(move.from) + 1}"
                        else -> squareName(move.from)
                    }
                }
                val isCapture = board.sq[move.to] != null
                pieceLetterSan(moving.type) + disambiguator + (if (isCapture) "x" else "") + squareName(move.to)
            }
        }
        val after = board.clone(); after.applyMove(move)
        val suffix = if (MoveGen.isCheckmate(after)) "#" else if (MoveGen.inCheck(after)) "+" else ""
        return base + suffix
    }

    /** "나이트 g1 → f3" 처럼 사람이 바로 읽을 설명 (SAN 도 괄호로 같이 보여줄 수 있게 따로 돌려줌) */
    fun koreanDescription(board: Board, move: Move): String {
        val moving = board.sq[move.from] ?: return "${squareName(move.from)} → ${squareName(move.to)}"
        val isCastleK = moving.type == PieceType.KING && move.to - move.from == 2
        val isCastleQ = moving.type == PieceType.KING && move.from - move.to == 2
        if (isCastleK) return "캐슬링 (킹 쪽, 오-오)"
        if (isCastleQ) return "캐슬링 (퀸 쪽, 오-오-오)"
        val isCapture = board.sq[move.to] != null || (moving.type == PieceType.PAWN && move.to == board.epSquare)
        val promo = move.promotion?.let { " → ${pieceNameKo(it)}로 승진" } ?: ""
        val capTxt = if (isCapture) " (상대 기물 잡기)" else ""
        return "${pieceNameKo(moving.type)}: ${squareName(move.from)} → ${squareName(move.to)}$capTxt$promo"
    }
}
