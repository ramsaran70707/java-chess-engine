package chess;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Chess position on a 0x88 board.
 *
 * <p>Squares are {@code rank * 16 + file}; a square is on the board iff {@code (sq & 0x88) == 0},
 * which makes off-board detection a single AND. Pieces are signed ints: white is positive,
 * black negative, with |piece| in {PAWN..KING}.</p>
 */
public final class Board {
    public static final int EMPTY = 0, PAWN = 1, KNIGHT = 2, BISHOP = 3, ROOK = 4, QUEEN = 5, KING = 6;
    public static final int WHITE = 1, BLACK = -1;
    public static final String START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";

    static final int[] KNIGHT_DIRS = {33, 31, 18, 14, -33, -31, -18, -14};
    static final int[] KING_DIRS = {1, -1, 16, -16, 17, 15, -17, -15};
    static final int[] BISHOP_DIRS = {17, 15, -17, -15};
    static final int[] ROOK_DIRS = {1, -1, 16, -16};

    // Castling-right bits
    static final int WK = 1, WQ = 2, BK = 4, BQ = 8;

    // ---- Zobrist hashing keys --------------------------------------------------
    private static final long[][] Z_PIECE = new long[13][128];
    private static final long[] Z_CASTLE = new long[16];
    private static final long[] Z_EP = new long[8];
    private static final long Z_SIDE;

    static {
        Random r = new Random(0xC0FFEE);
        for (long[] row : Z_PIECE) for (int i = 0; i < 128; i++) row[i] = r.nextLong();
        for (int i = 0; i < 16; i++) Z_CASTLE[i] = r.nextLong();
        for (int i = 0; i < 8; i++) Z_EP[i] = r.nextLong();
        Z_SIDE = r.nextLong();
    }

    // ---- state ---------------------------------------------------------------------
    final int[] sq = new int[128];
    int side = WHITE;
    int castling;
    int epSquare = -1;
    int halfmove;
    int fullmove = 1;
    long hash;
    final int[] kingSq = new int[2]; // [0] white, [1] black

    // Undo stack
    private final int[] undoCaptured = new int[1024];
    private final int[] undoCastling = new int[1024];
    private final int[] undoEp = new int[1024];
    private final int[] undoHalfmove = new int[1024];
    private final long[] undoHash = new long[1024];
    final long[] history = new long[1024]; // position hashes for repetition detection
    int ply;

    public Board() {
        this(START_FEN);
    }

    public Board(String fen) {
        setFen(fen);
    }

    private static int zIndex(int piece) {
        return piece + 6; // -6..6 -> 0..12
    }

    static int kingIdx(int color) {
        return color == WHITE ? 0 : 1;
    }

    public static boolean onBoard(int s) {
        return (s & 0x88) == 0;
    }

    public static String squareName(int s) {
        return "" + (char) ('a' + (s & 7)) + (char) ('1' + (s >> 4));
    }

    public static int parseSquare(String name) {
        return (name.charAt(1) - '1') * 16 + (name.charAt(0) - 'a');
    }

    // ---- FEN -------------------------------------------------------------------------
    public void setFen(String fen) {
        java.util.Arrays.fill(sq, EMPTY);
        String[] parts = fen.trim().split("\\s+");
        if (parts.length < 4) throw new IllegalArgumentException("invalid FEN: " + fen);
        int rank = 7, file = 0;
        for (char c : parts[0].toCharArray()) {
            if (c == '/') {
                rank--;
                file = 0;
            } else if (Character.isDigit(c)) {
                file += c - '0';
            } else {
                int p = "pnbrqk".indexOf(Character.toLowerCase(c)) + 1;
                if (p == 0 || rank < 0 || file > 7) throw new IllegalArgumentException("invalid FEN: " + fen);
                int s = rank * 16 + file;
                sq[s] = Character.isUpperCase(c) ? p : -p;
                if (p == KING) kingSq[Character.isUpperCase(c) ? 0 : 1] = s;
                file++;
            }
        }
        side = parts[1].equals("w") ? WHITE : BLACK;
        castling = 0;
        for (char c : parts[2].toCharArray()) {
            castling |= switch (c) {
                case 'K' -> WK;
                case 'Q' -> WQ;
                case 'k' -> BK;
                case 'q' -> BQ;
                default -> 0;
            };
        }
        epSquare = parts[3].equals("-") ? -1 : parseSquare(parts[3]);
        halfmove = parts.length > 4 ? Integer.parseInt(parts[4]) : 0;
        fullmove = parts.length > 5 ? Integer.parseInt(parts[5]) : 1;
        ply = 0;
        hash = computeHash();
        history[0] = hash;
    }

    public String toFen() {
        StringBuilder sb = new StringBuilder();
        for (int rank = 7; rank >= 0; rank--) {
            int empty = 0;
            for (int file = 0; file < 8; file++) {
                int p = sq[rank * 16 + file];
                if (p == EMPTY) {
                    empty++;
                    continue;
                }
                if (empty > 0) {
                    sb.append(empty);
                    empty = 0;
                }
                char c = "pnbrqk".charAt(Math.abs(p) - 1);
                sb.append(p > 0 ? Character.toUpperCase(c) : c);
            }
            if (empty > 0) sb.append(empty);
            if (rank > 0) sb.append('/');
        }
        sb.append(side == WHITE ? " w " : " b ");
        String c = (castling & WK) != 0 ? "K" : "";
        c += (castling & WQ) != 0 ? "Q" : "";
        c += (castling & BK) != 0 ? "k" : "";
        c += (castling & BQ) != 0 ? "q" : "";
        sb.append(c.isEmpty() ? "-" : c).append(' ');
        sb.append(epSquare < 0 ? "-" : squareName(epSquare));
        sb.append(' ').append(halfmove).append(' ').append(fullmove);
        return sb.toString();
    }

    long computeHash() {
        long h = 0;
        for (int s = 0; s < 128; s++) if (onBoard(s) && sq[s] != EMPTY) h ^= Z_PIECE[zIndex(sq[s])][s];
        h ^= Z_CASTLE[castling];
        if (epSquare >= 0) h ^= Z_EP[epSquare & 7];
        if (side == BLACK) h ^= Z_SIDE;
        return h;
    }

    public long hash() {
        return hash;
    }

    public int sideToMove() {
        return side;
    }

    public int pieceAt(int s) {
        return sq[s];
    }

    // ---- attack detection --------------------------------------------------------------
    /** Is square {@code s} attacked by pieces of color {@code by}? */
    public boolean isAttacked(int s, int by) {
        // Pawns: a white pawn attacks s from s-15 / s-17
        int pawn = PAWN * by;
        int[] pawnFrom = by == WHITE ? new int[]{s - 15, s - 17} : new int[]{s + 15, s + 17};
        for (int f : pawnFrom) if (onBoard(f) && sq[f] == pawn) return true;
        for (int d : KNIGHT_DIRS) {
            int f = s + d;
            if (onBoard(f) && sq[f] == KNIGHT * by) return true;
        }
        for (int d : KING_DIRS) {
            int f = s + d;
            if (onBoard(f) && sq[f] == KING * by) return true;
        }
        for (int d : BISHOP_DIRS) {
            for (int f = s + d; onBoard(f); f += d) {
                int p = sq[f];
                if (p != EMPTY) {
                    if (p == BISHOP * by || p == QUEEN * by) return true;
                    break;
                }
            }
        }
        for (int d : ROOK_DIRS) {
            for (int f = s + d; onBoard(f); f += d) {
                int p = sq[f];
                if (p != EMPTY) {
                    if (p == ROOK * by || p == QUEEN * by) return true;
                    break;
                }
            }
        }
        return false;
    }

    public boolean inCheck() {
        return isAttacked(kingSq[kingIdx(side)], -side);
    }

    // ---- move generation ------------------------------------------------------------------
    /** Pseudo-legal moves (may leave own king in check). */
    public int generate(int[] out, boolean capturesOnly) {
        int n = 0;
        int us = side;
        for (int s = 0; s < 128; s++) {
            if (!onBoard(s)) {
                s += 7;
                continue;
            }
            int p = sq[s];
            if (p == EMPTY || Integer.signum(p) != us) continue;
            switch (Math.abs(p)) {
                case PAWN -> n = pawnMoves(out, n, s, capturesOnly);
                case KNIGHT -> n = stepMoves(out, n, s, KNIGHT_DIRS, capturesOnly);
                case BISHOP -> n = slideMoves(out, n, s, BISHOP_DIRS, capturesOnly);
                case ROOK -> n = slideMoves(out, n, s, ROOK_DIRS, capturesOnly);
                case QUEEN -> {
                    n = slideMoves(out, n, s, BISHOP_DIRS, capturesOnly);
                    n = slideMoves(out, n, s, ROOK_DIRS, capturesOnly);
                }
                case KING -> {
                    n = stepMoves(out, n, s, KING_DIRS, capturesOnly);
                    if (!capturesOnly) n = castleMoves(out, n, s);
                }
                default -> throw new IllegalStateException("bad piece " + p);
            }
        }
        return n;
    }

    private int pawnMoves(int[] out, int n, int s, boolean capturesOnly) {
        int dir = side == WHITE ? 16 : -16;
        int startRank = side == WHITE ? 1 : 6;
        int promoRank = side == WHITE ? 7 : 0;
        int f = s + dir;
        if (onBoard(f) && sq[f] == EMPTY) {
            if ((f >> 4) == promoRank) {
                for (int promo = QUEEN; promo >= KNIGHT; promo--) out[n++] = Move.make(s, f, promo, 0);
            } else if (!capturesOnly) {
                out[n++] = Move.make(s, f, 0, 0);
                int f2 = f + dir;
                if ((s >> 4) == startRank && sq[f2] == EMPTY) out[n++] = Move.make(s, f2, 0, Move.DOUBLE);
            }
        }
        for (int cd : new int[]{dir + 1, dir - 1}) {
            int c = s + cd;
            if (!onBoard(c)) continue;
            int target = sq[c];
            if (target != EMPTY && Integer.signum(target) == -side) {
                if ((c >> 4) == promoRank) {
                    for (int promo = QUEEN; promo >= KNIGHT; promo--) out[n++] = Move.make(s, c, promo, Move.CAPTURE);
                } else {
                    out[n++] = Move.make(s, c, 0, Move.CAPTURE);
                }
            } else if (c == epSquare) {
                out[n++] = Move.make(s, c, 0, Move.CAPTURE | Move.EP);
            }
        }
        return n;
    }

    private int stepMoves(int[] out, int n, int s, int[] dirs, boolean capturesOnly) {
        for (int d : dirs) {
            int f = s + d;
            if (!onBoard(f)) continue;
            int t = sq[f];
            if (t == EMPTY) {
                if (!capturesOnly) out[n++] = Move.make(s, f, 0, 0);
            } else if (Integer.signum(t) == -side) {
                out[n++] = Move.make(s, f, 0, Move.CAPTURE);
            }
        }
        return n;
    }

    private int slideMoves(int[] out, int n, int s, int[] dirs, boolean capturesOnly) {
        for (int d : dirs) {
            for (int f = s + d; onBoard(f); f += d) {
                int t = sq[f];
                if (t == EMPTY) {
                    if (!capturesOnly) out[n++] = Move.make(s, f, 0, 0);
                } else {
                    if (Integer.signum(t) == -side) out[n++] = Move.make(s, f, 0, Move.CAPTURE);
                    break;
                }
            }
        }
        return n;
    }

    private int castleMoves(int[] out, int n, int s) {
        if (side == WHITE && s == 4) {
            if ((castling & WK) != 0 && sq[5] == EMPTY && sq[6] == EMPTY && sq[7] == ROOK
                    && !isAttacked(4, BLACK) && !isAttacked(5, BLACK) && !isAttacked(6, BLACK))
                out[n++] = Move.make(4, 6, 0, Move.CASTLE);
            if ((castling & WQ) != 0 && sq[3] == EMPTY && sq[2] == EMPTY && sq[1] == EMPTY && sq[0] == ROOK
                    && !isAttacked(4, BLACK) && !isAttacked(3, BLACK) && !isAttacked(2, BLACK))
                out[n++] = Move.make(4, 2, 0, Move.CASTLE);
        } else if (side == BLACK && s == 116) {
            if ((castling & BK) != 0 && sq[117] == EMPTY && sq[118] == EMPTY && sq[119] == -ROOK
                    && !isAttacked(116, WHITE) && !isAttacked(117, WHITE) && !isAttacked(118, WHITE))
                out[n++] = Move.make(116, 118, 0, Move.CASTLE);
            if ((castling & BQ) != 0 && sq[115] == EMPTY && sq[114] == EMPTY && sq[113] == EMPTY
                    && sq[112] == -ROOK
                    && !isAttacked(116, WHITE) && !isAttacked(115, WHITE) && !isAttacked(114, WHITE))
                out[n++] = Move.make(116, 114, 0, Move.CASTLE);
        }
        return n;
    }

    /** Fully legal moves. */
    public List<Integer> legalMoves() {
        int[] buf = new int[256];
        int n = generate(buf, false);
        List<Integer> legal = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            if (makeMove(buf[i])) {
                legal.add(buf[i]);
                unmakeMove(buf[i]);
            }
        }
        return legal;
    }

    // ---- make / unmake ----------------------------------------------------------------------
    private void put(int s, int p) {
        if (sq[s] != EMPTY) hash ^= Z_PIECE[zIndex(sq[s])][s];
        sq[s] = p;
        if (p != EMPTY) hash ^= Z_PIECE[zIndex(p)][s];
    }

    // Castling rights that survive a move touching each square.
    private static final int[] CASTLE_MASK = new int[128];

    static {
        java.util.Arrays.fill(CASTLE_MASK, 15);
        CASTLE_MASK[0] = 15 & ~WQ;
        CASTLE_MASK[7] = 15 & ~WK;
        CASTLE_MASK[4] = 15 & ~(WK | WQ);
        CASTLE_MASK[112] = 15 & ~BQ;
        CASTLE_MASK[119] = 15 & ~BK;
        CASTLE_MASK[116] = 15 & ~(BK | BQ);
    }

    /**
     * Plays a pseudo-legal move. Returns false (and restores the position) if it would
     * leave the mover's king in check.
     */
    public boolean makeMove(int m) {
        int from = Move.from(m), to = Move.to(m);
        int piece = sq[from];
        int captured = sq[to];

        undoCaptured[ply] = captured;
        undoCastling[ply] = castling;
        undoEp[ply] = epSquare;
        undoHalfmove[ply] = halfmove;
        undoHash[ply] = hash;

        hash ^= Z_CASTLE[castling];
        if (epSquare >= 0) hash ^= Z_EP[epSquare & 7];

        put(to, piece);
        put(from, EMPTY);

        if (Move.isEp(m)) {
            int capSq = to - 16 * side;
            undoCaptured[ply] = sq[capSq];
            put(capSq, EMPTY);
        } else if (Move.isCastle(m)) {
            switch (to) {
                case 6 -> { put(5, sq[7]); put(7, EMPTY); }
                case 2 -> { put(3, sq[0]); put(0, EMPTY); }
                case 118 -> { put(117, sq[119]); put(119, EMPTY); }
                case 114 -> { put(115, sq[112]); put(112, EMPTY); }
                default -> throw new IllegalStateException("bad castle " + Move.toUci(m));
            }
        }
        int promo = Move.promo(m);
        if (promo != 0) put(to, promo * side);

        if (Math.abs(piece) == KING) kingSq[kingIdx(side)] = to;
        castling &= CASTLE_MASK[from] & CASTLE_MASK[to];
        epSquare = Move.isDouble(m) ? (from + to) / 2 : -1;
        halfmove = (Math.abs(piece) == PAWN || undoCaptured[ply] != EMPTY) ? 0 : halfmove + 1;
        if (side == BLACK) fullmove++;

        hash ^= Z_CASTLE[castling];
        if (epSquare >= 0) hash ^= Z_EP[epSquare & 7];
        side = -side;
        hash ^= Z_SIDE;
        ply++;
        history[ply] = hash;

        if (isAttacked(kingSq[kingIdx(-side)], side)) {
            unmakeMove(m);
            return false;
        }
        return true;
    }

    public void unmakeMove(int m) {
        ply--;
        side = -side;
        if (side == BLACK) fullmove--;
        int from = Move.from(m), to = Move.to(m);
        int piece = Move.promo(m) != 0 ? PAWN * side : sq[to];

        sq[from] = piece;
        sq[to] = Move.isEp(m) ? EMPTY : undoCaptured[ply];
        if (Move.isEp(m)) sq[to - 16 * side] = undoCaptured[ply];
        if (Move.isCastle(m)) {
            switch (to) {
                case 6 -> { sq[7] = sq[5]; sq[5] = EMPTY; }
                case 2 -> { sq[0] = sq[3]; sq[3] = EMPTY; }
                case 118 -> { sq[119] = sq[117]; sq[117] = EMPTY; }
                case 114 -> { sq[112] = sq[115]; sq[115] = EMPTY; }
                default -> throw new IllegalStateException();
            }
        }
        if (Math.abs(piece) == KING) kingSq[kingIdx(side)] = from;
        castling = undoCastling[ply];
        epSquare = undoEp[ply];
        halfmove = undoHalfmove[ply];
        hash = undoHash[ply];
    }

    /** Null move for null-move pruning: pass the turn. */
    public void makeNull() {
        undoEp[ply] = epSquare;
        undoHash[ply] = hash;
        undoHalfmove[ply] = halfmove;
        if (epSquare >= 0) hash ^= Z_EP[epSquare & 7];
        epSquare = -1;
        side = -side;
        hash ^= Z_SIDE;
        halfmove++;
        ply++;
        history[ply] = hash;
    }

    public void unmakeNull() {
        ply--;
        side = -side;
        epSquare = undoEp[ply];
        hash = undoHash[ply];
        halfmove = undoHalfmove[ply];
    }

    /** Draw by repetition (twice in the search path counts) or the 50-move rule. */
    public boolean isDrawByRule() {
        if (halfmove >= 100) return true;
        for (int i = ply - 2; i >= Math.max(0, ply - halfmove); i -= 2) {
            if (history[i] == hash) return true;
        }
        return false;
    }

    /** Parses a UCI move string ("e2e4", "e7e8q") into a legal move, or returns 0. */
    public int parseUci(String text) {
        for (int m : legalMoves()) if (Move.toUci(m).equals(text)) return m;
        return 0;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (int rank = 7; rank >= 0; rank--) {
            sb.append(rank + 1).append("  ");
            for (int file = 0; file < 8; file++) {
                int p = sq[rank * 16 + file];
                char c = p == EMPTY ? '.' : "pnbrqk".charAt(Math.abs(p) - 1);
                sb.append(p > 0 ? Character.toUpperCase(c) : c).append(' ');
            }
            sb.append('\n');
        }
        sb.append("   a b c d e f g h\n");
        return sb.toString();
    }
}
