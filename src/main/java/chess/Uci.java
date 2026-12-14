package chess;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;

/**
 * Universal Chess Interface front end, so the engine plugs into GUIs such as
 * Arena, Cute Chess or BanksiaGUI. Extra commands: "d" (show board), "perft N".
 */
public final class Uci {
    private final Board board = new Board();
    private final Search search = new Search();
    private final PrintStream out;

    public Uci(PrintStream out) {
        this.out = out;
    }

    public static void main(String[] args) throws IOException {
        Uci uci = new Uci(System.out);
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String line;
        while ((line = in.readLine()) != null) {
            if (!uci.handle(line.trim())) break;
        }
    }

    /** Handles one command; returns false on "quit". */
    public boolean handle(String line) {
        if (line.isEmpty()) return true;
        String[] t = line.split("\\s+");
        switch (t[0]) {
            case "uci" -> {
                out.println("id name JavaChessEngine 1.0");
                out.println("id author the JavaChessEngine authors");
                out.println("uciok");
            }
            case "isready" -> out.println("readyok");
            case "ucinewgame" -> {
                search.clear();
                board.setFen(Board.START_FEN);
            }
            case "position" -> position(t);
            case "go" -> go(t);
            case "d" -> {
                out.print(board);
                out.println("Fen: " + board.toFen());
            }
            case "perft" -> {
                int depth = Integer.parseInt(t[1]);
                long start = System.currentTimeMillis();
                long total = 0;
                for (int m : board.legalMoves()) {
                    board.makeMove(m);
                    long n = Search.perft(board, depth - 1);
                    board.unmakeMove(m);
                    out.println(Move.toUci(m) + ": " + n);
                    total += n;
                }
                long ms = Math.max(1, System.currentTimeMillis() - start);
                out.println("\nNodes: " + total + "  (" + (total * 1000 / ms) + " nps)");
            }
            case "quit" -> {
                return false;
            }
            default -> out.println("info string unknown command: " + t[0]);
        }
        out.flush();
        return true;
    }

    private void position(String[] t) {
        int i = 1;
        if (t.length > 1 && t[1].equals("startpos")) {
            board.setFen(Board.START_FEN);
            i = 2;
        } else if (t.length > 1 && t[1].equals("fen")) {
            StringBuilder fen = new StringBuilder();
            i = 2;
            while (i < t.length && !t[i].equals("moves")) fen.append(t[i++]).append(' ');
            board.setFen(fen.toString());
        }
        if (i < t.length && t[i].equals("moves")) {
            for (i++; i < t.length; i++) {
                int m = board.parseUci(t[i]);
                if (m == 0) {
                    out.println("info string illegal move " + t[i]);
                    return;
                }
                board.makeMove(m);
            }
        }
    }

    private void go(String[] t) {
        int depth = 64;
        long movetime = 0, wtime = -1, btime = -1, winc = 0, binc = 0;
        for (int i = 1; i < t.length - 1; i++) {
            switch (t[i]) {
                case "depth" -> depth = Integer.parseInt(t[i + 1]);
                case "movetime" -> movetime = Long.parseLong(t[i + 1]);
                case "wtime" -> wtime = Long.parseLong(t[i + 1]);
                case "btime" -> btime = Long.parseLong(t[i + 1]);
                case "winc" -> winc = Long.parseLong(t[i + 1]);
                case "binc" -> binc = Long.parseLong(t[i + 1]);
                default -> { }
            }
        }
        long clock = board.sideToMove() == Board.WHITE ? wtime : btime;
        long inc = board.sideToMove() == Board.WHITE ? winc : binc;
        if (movetime == 0 && clock >= 0) movetime = Math.max(10, clock / 30 + inc / 2); // simple time management
        if (movetime == 0 && depth == 64) depth = 8;

        Search.Result r = search.search(board, depth, movetime, it -> {
            String score = it.isMate() ? "mate " + it.mateIn() : "cp " + it.score();
            long nps = it.nodes() * 1000 / Math.max(1, it.millis());
            out.println("info depth " + it.depth() + " score " + score + " nodes " + it.nodes()
                    + " nps " + nps + " time " + it.millis() + " pv " + Move.toUci(it.bestMove()));
        });
        out.println("bestmove " + (r == null ? "0000" : Move.toUci(r.bestMove())));
    }
}
