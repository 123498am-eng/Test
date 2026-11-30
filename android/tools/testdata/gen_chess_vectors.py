#!/usr/bin/env python3
"""
체스 엔진(Chess.kt/ChessMoveGen.kt/ChessNotation.kt) 시험 기준값을,
"python-chess" (널리 쓰이는 독립 구현체) 로 만들어 JSON 으로 저장합니다.

이 스크립트가 만드는 포지션은 전부 python-chess 자신이 검증합니다
(이미 알려진 FEN 을 기억해서 베끼는 게 아니라, 수를 하나씩 두게 해서 python-chess 가
형식·합법성을 확인하게 하고, 체크메이트·스테일메이트 같은 결과도 python-chess 가 다시 확인합니다).

사용법: (가상환경에 python-chess 설치됨) /tmp/chessenv/bin/python3 gen_chess_vectors.py <출력폴더>
"""
import sys, os, json
import chess

OUT = sys.argv[1] if len(sys.argv) > 1 else "."
os.makedirs(OUT, exist_ok=True)


def perft(board: chess.Board, depth: int) -> int:
    if depth == 0:
        return 1
    n = 0
    for mv in board.legal_moves:
        board.push(mv)
        n += perft(board, depth - 1)
        board.pop()
    return n


def dump_position(board: chess.Board):
    legal = sorted(mv.uci() for mv in board.legal_moves)
    sans = {}
    for mv in board.legal_moves:
        sans[mv.uci()] = board.san(mv)
    return {
        "fen": board.fen(),
        "legal_uci": legal,
        "san": sans,
        "is_check": board.is_check(),
        "is_checkmate": board.is_checkmate(),
        "is_stalemate": board.is_stalemate(),
        "is_insufficient_material": board.is_insufficient_material(),
    }


result = {}

# ---------------------------------------------------------------- perft (시작 위치)
b = chess.Board()
result["perft_startpos"] = {str(d): perft(chess.Board(), d) for d in range(0, 6)}
print("perft startpos:", result["perft_startpos"])

# Kiwipete 류: 캐슬링(양쪽 다 양방향)·앙파상 가능성을 많이 만드는 유명한 시험 포지션.
# (체스 프로그래밍에서 표준으로 쓰는 FEN 이지만, 우리 엔진이 아니라 python-chess 로 합법성과
#  perft 값을 다시 계산하므로 이 FEN 자체가 틀렸어도 — 그냥 python-chess 가 둘 수 있는 포지션이면 — 결과는 신뢰할 수 있음)
kiwi_fen = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1"
kiwi = chess.Board(kiwi_fen)
result["perft_kiwipete"] = {"fen": kiwi_fen, "values": {str(d): perft(chess.Board(kiwi_fen), d) for d in range(0, 4)}}
print("perft kiwipete:", result["perft_kiwipete"])

# ---------------------------------------------------------------- 여러 위치의 "합법 수 전부" 교차검증용
positions = []

b = chess.Board()
positions.append(("start", dump_position(b)))

# 유명한 오프닝 수순 몇 개를 "두게 시켜서" 만든 위치 (push_san 이 실패하면 여기서 바로 예외가 남)
def play(sans):
    bb = chess.Board()
    for s in sans:
        bb.push_san(s)
    return bb

opening1 = play(["e4", "e5", "Nf3", "Nc6", "Bb5", "a6", "Ba4", "Nf6", "O-O", "Be7"])
positions.append(("ruy_lopez_castled", dump_position(opening1)))

opening2 = play(["e4", "c5", "Nf3", "d6", "d4", "cxd4", "Nxd4", "Nf6", "Nc3", "a6"])
positions.append(("sicilian_najdorf", dump_position(opening2)))

# 앙파상이 "가능한" 위치 (아직 두지 않음 — 다음 수로 가능한지가 핵심)
ep_ready = play(["e4", "a6", "e5", "d5"])
positions.append(("en_passant_available", dump_position(ep_ready)))
assert "e5d6" in [m.uci() for m in ep_ready.legal_moves], "앙파상 수가 합법 수 목록에 없음?!"

# 앙파상을 실제로 둔 뒤
ep_done = chess.Board(ep_ready.fen())
ep_done.push_san("exd6")
positions.append(("en_passant_done", dump_position(ep_done)))

# 양쪽 다 캐슬링 가능한 위치 (양쪽 룩·킹 다 살아있고 안 움직임)
castle_ready = play(["Nf3", "Nf6", "g3", "g6", "Bg2", "Bg7", "O-O", "O-O"])
positions.append(("both_sides_castled", dump_position(castle_ready)))

# ---------------------------------------------------------------- 체크메이트 (유명한 수순으로 "두게 시켜서" 확인)
fools = play(["f3", "e5", "g4", "Qh4#"])
assert fools.is_checkmate(), "폴스메이트 수순이 실제로는 체크메이트가 아님?!"
positions.append(("fools_mate", dump_position(fools)))

scholars = play(["e4", "e5", "Qh5", "Nc6", "Bc4", "Nf6", "Qxf7#"])
assert scholars.is_checkmate(), "스칼라스메이트 수순이 실제로는 체크메이트가 아님?!"
positions.append(("scholars_mate", dump_position(scholars)))

# 간단한 뒷줄 메이트 하나를 직접 구성 (기물 배치로, python-chess 로 자기검증)
bb = chess.Board(None)
bb.set_piece_at(chess.G1, chess.Piece(chess.KING, chess.WHITE))
bb.set_piece_at(chess.F2, chess.Piece(chess.PAWN, chess.WHITE))
bb.set_piece_at(chess.G2, chess.Piece(chess.PAWN, chess.WHITE))
bb.set_piece_at(chess.H2, chess.Piece(chess.PAWN, chess.WHITE))
bb.set_piece_at(chess.A8, chess.Piece(chess.ROOK, chess.BLACK))
bb.set_piece_at(chess.E8, chess.Piece(chess.KING, chess.BLACK))
bb.turn = chess.BLACK
# 흑이 Ra1# 로 백을 뒷줄 메이트
mv = bb.parse_san("Ra1#")
bb.push(mv)
assert bb.is_checkmate(), "뒷줄 메이트 구성이 실제로는 체크메이트가 아님?!"
positions.append(("back_rank_mate", dump_position(bb)))

# ---------------------------------------------------------------- 스테일메이트 (기물 배치 후 python-chess 로 자기검증)
sm = chess.Board(None)
sm.set_piece_at(chess.A1, chess.Piece(chess.KING, chess.WHITE))
sm.set_piece_at(chess.C2, chess.Piece(chess.KING, chess.BLACK))
sm.set_piece_at(chess.B3, chess.Piece(chess.QUEEN, chess.BLACK))
sm.turn = chess.WHITE
assert sm.is_stalemate(), "스테일메이트 구성이 실제로는 스테일메이트가 아님?!"
positions.append(("stalemate", dump_position(sm)))

# ---------------------------------------------------------------- 승진 (기물 배치로 구성)
promo = chess.Board(None)
promo.set_piece_at(chess.E7, chess.Piece(chess.PAWN, chess.WHITE))
promo.set_piece_at(chess.E1, chess.Piece(chess.KING, chess.WHITE))
promo.set_piece_at(chess.A8, chess.Piece(chess.KING, chess.BLACK))
promo.set_piece_at(chess.D8, chess.Piece(chess.ROOK, chess.BLACK))  # e8 은 비워 둬서 전진 승진도, exd8 포획 승진도 다 가능하게
promo.turn = chess.WHITE
positions.append(("promotion_ready", dump_position(promo)))

# ---------------------------------------------------------------- 무승부: 부족한 전력
km = chess.Board(None); km.set_piece_at(chess.A1, chess.Piece(chess.KING, chess.WHITE)); km.set_piece_at(chess.H8, chess.Piece(chess.KING, chess.BLACK)); km.turn = chess.WHITE
assert km.is_insufficient_material()
positions.append(("king_vs_king", dump_position(km)))

kn = chess.Board(km.fen()); kn.set_piece_at(chess.B1, chess.Piece(chess.KNIGHT, chess.WHITE))
assert kn.is_insufficient_material()
positions.append(("king_knight_vs_king", dump_position(kn)))

# ---------------------------------------------------------------- 공짜로 기물을 따는 위치 (탐색 품질 시험용)
hang = chess.Board(None)
hang.set_piece_at(chess.E1, chess.Piece(chess.KING, chess.WHITE))
hang.set_piece_at(chess.A8, chess.Piece(chess.KING, chess.BLACK))
hang.set_piece_at(chess.D4, chess.Piece(chess.QUEEN, chess.WHITE))
hang.set_piece_at(chess.D7, chess.Piece(chess.KNIGHT, chess.BLACK))  # 아무도 지키지 않는 나이트
hang.turn = chess.WHITE
positions.append(("hanging_knight", dump_position(hang)))
after_hang = chess.Board(hang.fen()); after_hang.push(chess.Move.from_uci("d4d7"))
assert len(after_hang.attackers(chess.BLACK, chess.D7)) == 0, "잡은 뒤에도 안전해야 '공짜'로 따는 시험이 됨"
assert not any(after_hang.is_capture(m) and m.to_square == chess.D7 for m in after_hang.legal_moves), "되잡는 수가 없어야 함"

result["positions"] = dict(positions)

with open(os.path.join(OUT, "chess_positions.json"), "w", encoding="utf-8") as f:
    json.dump(result, f, ensure_ascii=False, indent=0)

print("저장 완료:", os.path.join(OUT, "chess_positions.json"), "포지션", len(positions) + 2, "개")
