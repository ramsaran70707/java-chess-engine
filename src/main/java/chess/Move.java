package chess;

/**
 * Moves are packed into a single int (no allocation in the search):
 * bits 0-6 from square, 7-13 to square, 14-16 promotion piece, 17-20 flags.
 */
public final class Move {
    public static final int CAPTURE = 1, EP = 2, CASTLE = 4, DOUBLE = 8;

    private Move() {
    }

    public static int make(int from, int to, int promo, int flags) {
        return from | (to << 7) | (promo << 14) | (flags << 17);
    }

    public static int from(int m) {
        return m & 0x7F;
    }

    public static int to(int m) {
        return (m >> 7) & 0x7F;
    }

    public static int promo(int m) {
        return (m >> 14) & 0x7;
    }

    public static int flags(int m) {
        return m >> 17;
    }

    public static boolean isCapture(int m) {
        return (flags(m) & CAPTURE) != 0;
    }

    public static boolean isEp(int m) {
        return (flags(m) & EP) != 0;
    }

    public static boolean isCastle(int m) {
        return (flags(m) & CASTLE) != 0;
    }

    public static boolean isDouble(int m) {
        return (flags(m) & DOUBLE) != 0;
    }

    public static String toUci(int m) {
        if (m == 0) return "0000";
        String s = Board.squareName(from(m)) + Board.squareName(to(m));
        int p = promo(m);
        return p == 0 ? s : s + "pnbrqk".charAt(p - 1);
    }
}
