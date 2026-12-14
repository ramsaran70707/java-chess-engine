# Java Chess Engine

A complete chess engine in pure Java 17, with **no dependencies**. It has a **perft-verified** legal move generator, an alpha-beta search with modern pruning techniques, a tapered evaluation, and the **UCI protocol**, so it plugs into any chess GUI (Arena, Cute Chess, BanksiaGUI, En Croissant) and you can play against it.

```
$ java -cp build chess.Uci
position startpos moves e2e4
go movetime 2000
info depth 10 score cp -15 nodes 677602 nps 1142667 time 593 pv e7e5
info depth 11 score cp -10 nodes 1045743 nps 1283120 time 815 pv e7e5
info depth 12 score cp -11 nodes 2175528 nps 1409020 time 1544 pv e7e5
bestmove e7e5
```

## Features

**Board and move generation** (`Board.java`, `Move.java`)
- A **0x88 board**: off-board detection is one bitwise AND (`sq & 0x88`)
- Full rules: castling (through-check rules included), en passant, all promotions, the fifty-move rule and threefold repetition
- **Moves packed into a single `int`**, so the search allocates nothing in its hot loop
- Incremental **Zobrist hashing**, updated on make/unmake
- FEN parsing and output

**Search** (`Search.java`)
- Iterative deepening **principal-variation search** (negamax alpha-beta)
- **Transposition table** with depth-preferred replacement and mate scores adjusted for distance
- **Quiescence search** with delta pruning, to avoid the horizon effect
- **Null-move pruning**, **late-move reductions**, check extensions and mate-distance pruning
- Move ordering: TT move, then **MVV-LVA** captures, promotions, **killer moves**, then the **history heuristic**
- Time management for `wtime`/`btime`/`winc`/`binc`, `movetime` and `depth`

**Evaluation** (`Eval.java`)
- Tapered evaluation: middlegame and endgame material plus piece-square tables, blended by game phase

## Build and run

Needs a JDK 17 or newer.

```bash
./build.sh            # Windows: build.bat
java -cp build chess.Uci
```

To play against it in a GUI, add a new engine whose command is `java -cp /path/to/build chess.Uci`.

Extra console commands: `d` shows the board and FEN, and `perft N` counts move paths with a per-move breakdown.

## Tests

```bash
java -cp build chess.EngineTest           # quick (~1 s)
java -cp build chess.EngineTest --deep    # adds the deeper perft depths
```

**Perft** counts every legal move sequence to a given depth and compares it with published reference numbers. It is the standard way to prove a move generator is correct, because a single bug in castling, en passant, pins or promotions changes the count.

| Position | Depth | Nodes |
|---|---|---|
| Start position | 5 | 4,865,609 ✓ |
| "Kiwipete" (castling, pins, en passant) | 4 | 4,085,603 ✓ |
| Position 3 (en passant edge cases) | 5 | 674,624 ✓ |
| Position 4 (promotions, checks) | 4 | 422,333 ✓ |
| Position 5 | 4 | 2,103,487 ✓ |

Other tests cover FEN round-trips, make/unmake restoring both the position and the Zobrist hash for every move, hash equality across transpositions, checkmate and stalemate detection, repetition and fifty-move draws, tactical puzzles (mate in 1, mate in 2, winning hanging material, avoiding a defended pawn, promoting), the time limit, and a UCI session.

## Project layout

```
src/main/java/chess/
├── Board.java    # 0x88 board, FEN, move generation, make/unmake, Zobrist
├── Move.java     # int-packed move encoding
├── Eval.java     # tapered PST evaluation
├── Search.java   # PVS, TT, quiescence, pruning, ordering, perft
└── Uci.java      # UCI protocol front end
src/test/java/chess/EngineTest.java
```

## Ideas for extension

Bitboards with magic move generation, static exchange evaluation, pawn-structure and king-safety terms, an opening book, and multi-threaded Lazy SMP search.

## License

MIT
