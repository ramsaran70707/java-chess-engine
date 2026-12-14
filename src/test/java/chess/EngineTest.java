package chess;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Dependency-free test runner. Run with: java -cp build chess.EngineTest [--deep]
 *
 * <p>Perft results are compared with the published reference counts from the
 * Chess Programming Wiki; they exercise castling, en passant, promotions,
 * pins and checks.</p>
 */
public final class EngineTest {
    private static int passed, failed;
    private static final List<String> failures = new ArrayList<>();

    static final String KIWIPETE = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1";
    static final String POS3 = "8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1";
    static final String POS4 = "r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1";
    static final String POS5 = "rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8";
    static final String POS6 = "r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 w - - 0 10";

    public static void main(String[] args) {
        boolean deep = args.length > 0 && args[0].equals("--deep");

        // ---- move generation ------------------------------------------------------
        perft("startpos", Board.START_FEN, new long[]{20, 400, 8902, 197281}, deep ? 4865609L : -1);
        perft("kiwipete", KIWIPETE, new long[]{48, 2039, 97862}, deep ? 4085603L : -1);
        perft("position 3", POS3, new long[]{14, 191, 2812, 43238, 674624}, -1);
        perft("position 4", POS4, new long[]{6, 264, 9467}, deep ? 422333L : -1);
        perft("position 5", POS5, new long[]{44, 1486, 62379}, deep ? 2103487L : -1);
        perft("position 6", POS6, new long[]{46, 2079, 89890}, -1);

        // ---- board state -------------------------------------------------------------
        test("FEN round-trips", () -> {
            for (String fen : new String[]{Board.START_FEN, KIWIPETE, POS3, POS4, POS5, POS6,
                    "rnbqkbnr/pp1ppppp/8/2pP4/8/8/PPP1PPPP/RNBQKBNR w KQkq c6 0 2"}) {
                check(new Board(fen).toFen().equals(fen), "round trip " + fen);
            }
        });

        test("make/unmake restores position and hash", () -> {
            Board b = new Board(KIWIPETE);
            String fen = b.toFen();
            long hash = b.hash();
            for (int m : b.legalMoves()) {
                b.makeMove(m);
                check(b.hash() == b.computeHash(), "incremental hash after " + Move.toUci(m));
                b.unmakeMove(m);
                check(b.toFen().equals(fen) && b.hash() == hash, "restore after " + Move.toUci(m));
            }
        });

        test("transpositions give equal hashes", () -> {
            Board a = new Board();
            for (String m : "g1f3 g8f6 b1c3".split(" ")) a.makeMove(a.parseUci(m));
            Board b = new Board();
            for (String m : "b1c3 g8f6 g1f3".split(" ")) b.makeMove(b.parseUci(m));
            check(a.hash() == b.hash(), "same position, different move order");
        });

        test("checkmate and stalemate detection", () -> {
            Board mate = new Board("rnb1kbnr/pppp1ppp/8/4p3/6Pq/5P2/PPPPP2P/RNBQKBNR w KQkq - 1 3");
            check(mate.legalMoves().isEmpty() && mate.inCheck(), "fool's mate");
            Board stale = new Board("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1");
            check(stale.legalMoves().isEmpty() && !stale.inCheck(), "stalemate");
        });

        test("draw by repetition and fifty-move rule", () -> {
            Board b = new Board();
            for (String m : "g1f3 g8f6 f3g1 f6g8 g1f3".split(" ")) b.makeMove(b.parseUci(m));
            check(b.isDrawByRule(), "knight shuffle repeats the position");
            check(new Board("8/8/8/4k3/8/8/4K3/8 w - - 100 80").isDrawByRule(), "50-move rule");
        });

        // ---- search ------------------------------------------------------------------------
        test("finds mate in 1", () -> {
            Board b = new Board("6k1/5ppp/8/8/8/8/5PPP/3R2K1 w - - 0 1"); // back-rank mate
            Search.Result r = new Search().search(b, 4, 0, null);
            check(Move.toUci(r.bestMove()).equals("d1d8") && r.mateIn() == 1,
                    "expected d1d8 mate 1, got " + Move.toUci(r.bestMove()) + " mate " + r.mateIn());
        });

        test("finds mate in 2", () -> {
            Board b = new Board("r2qkb1r/pp2nppp/3p4/2pNN1B1/2BnP3/3P4/PPP2PPP/R2bK2R w KQkq - 1 1"); // Nf6+ gxf6 Bxf7#
            Search.Result r = new Search().search(b, 6, 0, null);
            check(r.mateIn() == 2, "expected mate in 2, got score " + r.score() + " move " + Move.toUci(r.bestMove()));
        });

        test("wins hanging material", () -> {
            Board b = new Board("4k3/8/8/3q4/8/8/3R4/4K3 w - - 0 1"); // rook takes undefended queen
            Search.Result r = new Search().search(b, 4, 0, null);
            check(Move.toUci(r.bestMove()).equals("d2d5"), "expected d2d5, got " + Move.toUci(r.bestMove()));
        });

        test("avoids a poisoned capture", () -> {
            // Taking the pawn on d5 loses the queen to ...e6xd5? No: the pawn is defended by e6.
            Board b = new Board("4k3/8/4p3/3p4/8/8/8/3QK3 w - - 0 1");
            Search.Result r = new Search().search(b, 5, 0, null);
            check(!Move.toUci(r.bestMove()).equals("d1d5"), "queen should not take a defended pawn");
        });

        test("promotes to a queen", () -> {
            Board b = new Board("8/4P1k1/8/8/8/8/8/4K3 w - - 0 1");
            Search.Result r = new Search().search(b, 5, 0, null);
            check(Move.toUci(r.bestMove()).equals("e7e8q"), "expected e7e8q, got " + Move.toUci(r.bestMove()));
        });

        test("respects time limit", () -> {
            long start = System.currentTimeMillis();
            Search.Result r = new Search().search(new Board(KIWIPETE), 64, 300, null);
            long ms = System.currentTimeMillis() - start;
            check(r != null && r.bestMove() != 0 && ms < 1000, "searched " + ms + "ms");
        });

        // ---- UCI ---------------------------------------------------------------------------------
        test("UCI protocol", () -> {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            Uci uci = new Uci(new PrintStream(buf, true));
            uci.handle("uci");
            uci.handle("isready");
            uci.handle("position startpos moves e2e4 e7e5 g1f3");
            uci.handle("go depth 4");
            String out = buf.toString();
            check(out.contains("uciok") && out.contains("readyok"), "handshake");
            check(out.contains("info depth 4"), "info lines");
            String best = out.substring(out.lastIndexOf("bestmove ") + 9).trim();
            Board b = new Board();
            for (String m : "e2e4 e7e5 g1f3".split(" ")) b.makeMove(b.parseUci(m));
            check(b.parseUci(best) != 0, "bestmove " + best + " must be legal for black");
            check(!uci.handle("quit"), "quit returns false");
        });

        System.out.printf("%n%d passed, %d failed%n", passed, failed);
        failures.forEach(f -> System.out.println("  FAIL: " + f));
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void perft(String name, String fen, long[] expected, long deepExpected) {
        test("perft " + name, () -> {
            Board b = new Board(fen);
            for (int d = 1; d <= expected.length; d++) {
                long n = Search.perft(b, d);
                check(n == expected[d - 1], "depth " + d + ": expected " + expected[d - 1] + ", got " + n);
            }
            if (deepExpected > 0) {
                int d = expected.length + 1;
                long n = Search.perft(b, d);
                check(n == deepExpected, "depth " + d + ": expected " + deepExpected + ", got " + n);
            }
        });
    }

    private interface Body {
        void run();
    }

    private static String current;
    private static boolean currentOk;

    private static void test(String name, Body body) {
        current = name;
        currentOk = true;
        long start = System.nanoTime();
        try {
            body.run();
        } catch (RuntimeException e) {
            currentOk = false;
            failures.add(name + ": " + e);
        }
        long ms = (System.nanoTime() - start) / 1_000_000;
        System.out.printf("%s %s (%d ms)%n", currentOk ? "  ok  " : "  FAIL", name, ms);
        if (currentOk) passed++;
        else failed++;
    }

    private static void check(boolean cond, String what) {
        if (!cond) {
            currentOk = false;
            failures.add(current + ": " + what);
        }
    }
}
