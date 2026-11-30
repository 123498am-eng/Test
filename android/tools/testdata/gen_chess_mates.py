#!/usr/bin/env python3
"""
Stockfish(실제 설치된 외부 엔진, /usr/games/stockfish)로 "짧은 강제 외통" 포지션을 실제로 찾아서
JSON 으로 저장합니다. 포지션을 기억해서 베끼는 게 아니라, 무작위로 합법적인 수를 두면서 매 수마다
Stockfish 에게 "여기 외통이 보이나요?" 를 물어, 실제로 mate 가 보고된 판만 기록합니다.
그러니 여기 들어간 모든 포지션·정답 수는 Stockfish 자신이 확인한 것입니다.

사용법: /tmp/chessenv/bin/python3 gen_chess_mates.py <출력폴더>
"""
import sys, os, json, random, subprocess

OUT = sys.argv[1] if len(sys.argv) > 1 else "."
os.makedirs(OUT, exist_ok=True)
sys.path.insert(0, "/tmp/chessenv/lib/python3.13/site-packages")
import chess


class SF:
    def __init__(self, path="/usr/games/stockfish"):
        self.p = subprocess.Popen([path], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1)
        self._send("uci"); self._wait("uciok")
        self._send("setoption name Threads value 1")
        self._send("isready"); self._wait("readyok")

    def _send(self, s): self.p.stdin.write(s + "\n"); self.p.stdin.flush()

    def _wait(self, token):
        while True:
            line = self.p.stdout.readline()
            if token in line: return line

    def analyse(self, fen, depth):
        self._send(f"position fen {fen}")
        self._send(f"go depth {depth}")
        best = None; mate = None; pv = None
        while True:
            line = self.p.stdout.readline()
            if line.startswith("info") and " score mate " in line:
                parts = line.split()
                mate = int(parts[parts.index("mate") + 1])
                if "pv" in parts: pv = parts[parts.index("pv") + 1:]
            if line.startswith("bestmove"):
                best = line.split()[1]
                break
        return best, mate, pv

    def close(self):
        self._send("quit"); self.p.wait(timeout=5)


sf = SF()
random.seed(20261130)  # 재현 가능하게 (오늘 날짜를 씨앗으로)
found = {}
quota = {1: 2, 2: 2, 3: 2}
counts = {1: 0, 2: 0, 3: 0}
games_tried = 0
while any(counts[d] < quota[d] for d in quota) and games_tried < 1500:
    games_tried += 1
    b = chess.Board()
    for _ in range(random.randint(6, 50)):
        moves = list(b.legal_moves)
        if not moves or b.is_game_over():
            break
        # 체크·포획을 선호해서 날카로운(외통이 잘 나오는) 판을 더 자주 만듦
        checks = [m for m in moves if b.gives_check(m)]
        caps = [m for m in moves if b.is_capture(m)]
        pool = checks * 4 + caps * 2 + moves
        mv = random.choice(pool)
        b.push(mv)
        if b.is_game_over():
            break
        fen = b.fen()
        best, mate, pv = sf.analyse(fen, depth=10)
        if mate is not None and 1 <= mate <= 3 and counts[mate] < quota[mate]:
            key = f"mate_in_{mate}_{counts[mate]}"
            if any(v["fen"] == fen for v in found.values()):
                continue
            # python-chess 로 "진짜 그 수를 두면 뭐가 나오는지" 다시 확인 (SAN, 그 뒤 체크메이트 여부까지 체인으로)
            bb = chess.Board(fen)
            line_sans = []
            uci_line = [best] + (pv[1:] if pv else [])
            ok = True
            for u in uci_line:
                mv = chess.Move.from_uci(u)
                if mv not in bb.legal_moves:
                    ok = False; break
                line_sans.append(bb.san(mv)); bb.push(mv)
            if not ok:
                continue
            found[key] = {
                "fen": fen, "mate_in": mate, "best_uci": best,
                "pv_uci": uci_line, "pv_san": line_sans,
                "final_is_checkmate": bb.is_checkmate(),
            }
            counts[mate] += 1
            print("찾음:", key, fen, "최선수", best, "외통까지", mate, "수, 변화:", line_sans)

sf.close()
with open(os.path.join(OUT, "chess_mates.json"), "w", encoding="utf-8") as f:
    json.dump(found, f, ensure_ascii=False, indent=0)
print(f"{games_tried}판 시도해서 {len(found)}개 찾음 →", os.path.join(OUT, "chess_mates.json"))
