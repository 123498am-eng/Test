package com.selfcheck.app

/**
 * 체스 규칙 엔진의 기본 자료형 (순수 Kotlin, 안드로이드 API 없음 — 시험하기 쉽게 분리).
 *
 * 칸 번호: 0~63, index = rank*8 + file (file 0='a'~7='h', rank 0='1'(흰 쪽 첫 줄)~7='8').
 * 예: a1=0, h1=7, a8=56, h8=63.
 */
enum class PieceType { PAWN, KNIGHT, BISHOP, ROOK, QUEEN, KING }

enum class Side {
    WHITE, BLACK;
    fun opposite(): Side = if (this == WHITE) BLACK else WHITE
}

data class Piece(val type: PieceType, val side: Side) {
    /** FEN 글자 (흰=대문자, 검=소문자) */
    fun fenChar(): Char {
        val c = when (type) {
            PieceType.PAWN -> 'p'; PieceType.KNIGHT -> 'n'; PieceType.BISHOP -> 'b'
            PieceType.ROOK -> 'r'; PieceType.QUEEN -> 'q'; PieceType.KING -> 'k'
        }
        return if (side == Side.WHITE) c.uppercaseChar() else c
    }
}

fun fileOf(sq: Int): Int = sq % 8
fun rankOf(sq: Int): Int = sq / 8
fun squareOf(file: Int, rank: Int): Int = rank * 8 + file
fun onBoard(file: Int, rank: Int): Boolean = file in 0..7 && rank in 0..7

/** 칸 번호 → "e4" 같은 이름 */
fun squareName(sq: Int): String = "${('a' + fileOf(sq))}${rankOf(sq) + 1}"

/** "e4" 같은 이름 → 칸 번호. 형식이 아니면 null */
fun parseSquareName(s: String): Int? {
    if (s.length != 2) return null
    val f = s[0].lowercaseChar() - 'a'; val r = s[1] - '1'
    return if (onBoard(f, r)) squareOf(f, r) else null
}

fun pieceTypeFromFenChar(c: Char): PieceType? = when (c.lowercaseChar()) {
    'p' -> PieceType.PAWN; 'n' -> PieceType.KNIGHT; 'b' -> PieceType.BISHOP
    'r' -> PieceType.ROOK; 'q' -> PieceType.QUEEN; 'k' -> PieceType.KING
    else -> null
}

/**
 * 체스판 한 장의 상태 (기물 배치 + 차례 + 캐슬링 권리 + 앙파상 칸 + 수 시계).
 * 불변은 아니지만, 시험·탐색에서는 항상 [clone] 해서 바꿉니다.
 */
class Board private constructor(
    val sq: Array<Piece?>,
    var sideToMove: Side,
    var castleWK: Boolean,
    var castleWQ: Boolean,
    var castleBK: Boolean,
    var castleBQ: Boolean,
    var epSquare: Int?,
    var halfmoveClock: Int,
    var fullmoveNumber: Int,
) {
    fun clone(): Board = Board(sq.copyOf(), sideToMove, castleWK, castleWQ, castleBK, castleBQ, epSquare, halfmoveClock, fullmoveNumber)

    fun pieceAt(file: Int, rank: Int): Piece? = sq[squareOf(file, rank)]

    /** 기물 배치 + 차례 + 캐슬링 + 앙파상만 (수 시계 제외 — 삼수 동형 판정용 key) */
    fun positionKey(): String = fen().substringBeforeLast(' ').substringBeforeLast(' ')

    fun fen(): String = buildString {
        for (r in 7 downTo 0) {
            var empty = 0
            for (f in 0 until 8) {
                val p = sq[squareOf(f, r)]
                if (p == null) empty++
                else {
                    if (empty > 0) { append(empty); empty = 0 }
                    append(p.fenChar())
                }
            }
            if (empty > 0) append(empty)
            if (r > 0) append('/')
        }
        append(if (sideToMove == Side.WHITE) " w " else " b ")
        val castling = buildString { if (castleWK) append('K'); if (castleWQ) append('Q'); if (castleBK) append('k'); if (castleBQ) append('q') }
        append(castling.ifEmpty { "-" })
        append(' ').append(epSquare?.let { squareName(it) } ?: "-")
        append(' ').append(halfmoveClock)
        append(' ').append(fullmoveNumber)
    }

    companion object {
        const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

        fun startPos(): Board = fromFen(START_FEN)

        fun empty(): Board = Board(arrayOfNulls(64), Side.WHITE, false, false, false, false, null, 0, 1)

        /** FEN 문자열을 보드로. 형식이 잘못되면 예외 (사용자 입력은 호출하는 쪽에서 미리 검사) */
        fun fromFen(fen: String): Board {
            val parts = fen.trim().split(Regex("\\s+"))
            require(parts.size >= 4) { "FEN 에 칸은 있어도 차례·캐슬링·앙파상 칸이 있어야 해요" }
            val ranks = parts[0].split("/")
            require(ranks.size == 8) { "FEN 의 기물 배치는 '/'로 나뉜 8줄이어야 해요" }
            val arr = arrayOfNulls<Piece?>(64)
            for (i in 0 until 8) {
                val rankIdx = 7 - i
                var file = 0
                for (c in ranks[i]) {
                    if (c.isDigit()) {
                        file += c - '0'
                    } else {
                        val type = pieceTypeFromFenChar(c) ?: throw IllegalArgumentException("FEN 에 알 수 없는 기물 글자: $c")
                        require(file in 0..7) { "FEN 줄의 칸 수가 8을 넘어요" }
                        arr[squareOf(file, rankIdx)] = Piece(type, if (c.isUpperCase()) Side.WHITE else Side.BLACK)
                        file++
                    }
                }
                require(file == 8) { "FEN 의 ${8 - i}번째 줄 칸 수가 8이 아니에요" }
            }
            val side = if (parts[1] == "w") Side.WHITE else Side.BLACK
            val castling = parts[2]
            val ep = if (parts[3] == "-") null else parseSquareName(parts[3])
            val half = parts.getOrNull(4)?.toIntOrNull() ?: 0
            val full = parts.getOrNull(5)?.toIntOrNull() ?: 1
            return Board(arr, side, 'K' in castling, 'Q' in castling, 'k' in castling, 'q' in castling, ep, half, full)
        }
    }
}
