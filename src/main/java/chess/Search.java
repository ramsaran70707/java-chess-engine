package chess;

import java.util.function.Consumer;

/**
 * Iterative-deepening principal-variation search (negamax alpha-beta) with:
 * transposition table, quiescence search, null-move pruning, late-move reductions,
 * check extensions, MVV-LVA / killer / history move ordering, and mate-distance scoring.
 */
public final class Search {
    public static final int INF = 1_000_000;
    public static final int MATE = 100_000;
    private static final int MAX_PLY = 128;

    // ---- transposition table ---------------------------------------------------------
    private static final int EXACT = 0, LOWER = 1, UPPER = 2;
    private final int ttMask;
    private final long[] ttKey;
    private final int[] ttMove, ttScore, ttDepth, ttFlag;

    private final int[][] killers = new int[MAX_PLY][2];
    private final int[][] historyScore = new int[128][128];
    private final int[][] moveBuf = new int[MAX_PLY + 8][256];
    private final int[][] scoreBuf = new int[MAX_PLY + 8][256];

    private long nodes;
    private long deadline;
    private volatile boolean stopped;

    public record Result(int bestMove, int score, int depth, long nodes, long millis) {
        public boolean isMate() {
            return Math.abs(score) > MATE - MAX_PLY;
        }

        /** Moves to mate (positive = we mate), or 0 if not a mate score. */
        public int mateIn() {
            if (!isMate()) return 0;
            int plies = MATE - Math.abs(score);
            return (score > 0 ? 1 : -1) * ((plies + 1) / 2);
        }
    }

    public Search() {
        this(1 << 20);
    }

    public Search(int ttEntries) {
        int size = Integer.highestOneBit(ttEntries);
        ttMask = size - 1;
        ttKey = new long[size];
        ttMove = new int[size];
        ttScore = new int[size];
        ttDepth = new int[size];
        ttFlag = new int[size];
    }

    public void stop() {
        stopped = true;
    }

    public void clear() {
        java.util.Arrays.fill(ttKey, 0);
        for (int[] k : killers) java.util.Arrays.fill(k, 0);
        for (int[] h : historyScore) java.util.Arrays.fill(h, 0);
    }

    /**
     * Searches until {@code maxDepth} is reached or {@code millis} elapse.
     * {@code onIteration} is called after each completed depth (for UCI "info" lines).
     */
    public Result search(Board b, int maxDepth, long millis, Consumer<Result> onIteration) {
        long start = System.currentTimeMillis();
        deadline = millis > 0 ? start + millis : Long.MAX_VALUE;
        stopped = false;
        nodes = 0;
        Result best = null;
        int fallback = b.legalMoves().stream().findFirst().orElse(0);

        for (int depth = 1; depth <= maxDepth; depth++) {
            int score = negamax(b, depth, -INF, INF, 0, true);
            if (stopped && best != null) break;
            int move = probeMove(b.hash());
            best = new Result(move != 0 ? move : fallback, score, depth, nodes, System.currentTimeMillis() - start);
            if (onIteration != null) onIteration.accept(best);
            if (stopped) break;
            if (Math.abs(score) > MATE - MAX_PLY && depth >= MATE - Math.abs(score)) break; // forced mate found
            // Don't start an iteration we are unlikely to finish.
            if (millis > 0 && System.currentTimeMillis() - start > millis / 2) break;
        }
        return best;
    }

    private int probeMove(long key) {
        int i = (int) key & ttMask;
        return ttKey[i] == key ? ttMove[i] : 0;
    }

    private void store(long key, int depth, int score, int flag, int move, int ply) {
        int i = (int) key & ttMask;
        if (ttKey[i] == key && ttDepth[i] > depth && flag != EXACT) return; // keep deeper info
        // Mate scores are stored relative to this node, not the root.
        if (score > MATE - MAX_PLY) score += ply;
        else if (score < -MATE + MAX_PLY) score -= ply;
        ttKey[i] = key;
        ttDepth[i] = depth;
        ttScore[i] = score;
        ttFlag[i] = flag;
        ttMove[i] = move;
    }

    private boolean timeUp() {
        if ((nodes & 2047) == 0 && System.currentTimeMillis() > deadline) stopped = true;
        return stopped;
    }

    private int negamax(Board b, int depth, int alpha, int beta, int ply, boolean allowNull) {
        if (timeUp()) return 0;
        boolean root = ply == 0;
        boolean pv = beta - alpha > 1;
        if (!root && b.isDrawByRule()) return 0;
        if (ply >= MAX_PLY) return Eval.evaluate(b);

        // Mate-distance pruning
        alpha = Math.max(alpha, -MATE + ply);
        beta = Math.min(beta, MATE - ply - 1);
        if (alpha >= beta) return alpha;

        boolean inCheck = b.inCheck();
        if (inCheck) depth++; // check extension
        if (depth <= 0) return quiesce(b, alpha, beta, ply);
        nodes++;

        // Transposition table probe
        long key = b.hash();
        int ti = (int) key & ttMask;
        int ttBest = 0;
        if (ttKey[ti] == key) {
            ttBest = ttMove[ti];
            if (!pv && ttDepth[ti] >= depth) {
                int s = ttScore[ti];
                if (s > MATE - MAX_PLY) s -= ply;
                else if (s < -MATE + MAX_PLY) s += ply;
                int f = ttFlag[ti];
                if (f == EXACT || (f == LOWER && s >= beta) || (f == UPPER && s <= alpha)) return s;
            }
        }

        // Null-move pruning: if passing still fails high, the position is too good.
        if (allowNull && !pv && !inCheck && depth >= 3 && hasNonPawnMaterial(b) && Eval.evaluate(b) >= beta) {
            b.makeNull();
            int score = -negamax(b, depth - 3, -beta, -beta + 1, ply + 1, false);
            b.unmakeNull();
            if (stopped) return 0;
            if (score >= beta) return beta;
        }

        int[] moves = moveBuf[ply];
        int[] scores = scoreBuf[ply];
        int n = b.generate(moves, false);
        scoreMoves(b, moves, scores, n, ttBest, ply);

        int legal = 0, bestScore = -INF, bestMove = 0, origAlpha = alpha;
        for (int i = 0; i < n; i++) {
            pickNext(moves, scores, i, n);
            int m = moves[i];
            if (!b.makeMove(m)) continue;
            legal++;
            int score;
            boolean quiet = !Move.isCapture(m) && Move.promo(m) == 0;
            if (legal == 1) {
                score = -negamax(b, depth - 1, -beta, -alpha, ply + 1, true);
            } else {
                // Late-move reduction for quiet moves searched late in the list.
                int reduction = (depth >= 3 && legal > 3 && quiet && !inCheck && !b.inCheck()) ? 1 + legal / 12 : 0;
                score = -negamax(b, depth - 1 - reduction, -alpha - 1, -alpha, ply + 1, true);
                if (score > alpha && (reduction > 0 || score < beta))
                    score = -negamax(b, depth - 1, -beta, -alpha, ply + 1, true);
            }
            b.unmakeMove(m);
            if (stopped) return 0;

            if (score > bestScore) {
                bestScore = score;
                bestMove = m;
            }
            if (score > alpha) {
                alpha = score;
                if (score >= beta) {
                    if (quiet) {
                        if (killers[ply][0] != m) {
                            killers[ply][1] = killers[ply][0];
                            killers[ply][0] = m;
                        }
                        historyScore[Move.from(m)][Move.to(m)] += depth * depth;
                    }
                    break;
                }
            }
        }

        if (legal == 0) return inCheck ? -MATE + ply : 0; // checkmate or stalemate

        int flag = bestScore >= beta ? LOWER : (bestScore > origAlpha ? EXACT : UPPER);
        store(key, depth, bestScore, flag, bestMove, ply);
        return bestScore;
    }

    /** Searches captures only until the position is quiet, avoiding the horizon effect. */
    private int quiesce(Board b, int alpha, int beta, int ply) {
        if (timeUp()) return 0;
        nodes++;
        int standPat = Eval.evaluate(b);
        if (ply >= MAX_PLY) return standPat;
        if (standPat >= beta) return standPat;
        if (standPat > alpha) alpha = standPat;

        int[] moves = moveBuf[ply];
        int[] scores = scoreBuf[ply];
        int n = b.generate(moves, true);
        scoreMoves(b, moves, scores, n, 0, ply);
        for (int i = 0; i < n; i++) {
            pickNext(moves, scores, i, n);
            int m = moves[i];
            // Delta pruning: even winning this piece can't raise alpha.
            if (Move.promo(m) == 0 && !Move.isEp(m)
                    && standPat + Eval.pieceValue(b.sq[Move.to(m)]) + 200 < alpha) continue;
            if (!b.makeMove(m)) continue;
            int score = -quiesce(b, -beta, -alpha, ply + 1);
            b.unmakeMove(m);
            if (stopped) return 0;
            if (score >= beta) return score;
            if (score > alpha) alpha = score;
        }
        return alpha;
    }

    private void scoreMoves(Board b, int[] moves, int[] scores, int n, int ttBest, int ply) {
        for (int i = 0; i < n; i++) {
            int m = moves[i];
            if (m == ttBest) scores[i] = 10_000_000;
            else if (Move.isCapture(m)) {
                int victim = Move.isEp(m) ? Board.PAWN : Math.abs(b.sq[Move.to(m)]);
                int attacker = Math.abs(b.sq[Move.from(m)]);
                scores[i] = 1_000_000 + victim * 100 - attacker; // MVV-LVA
            } else if (Move.promo(m) != 0) scores[i] = 900_000 + Move.promo(m);
            else if (killers[ply][0] == m) scores[i] = 800_000;
            else if (killers[ply][1] == m) scores[i] = 700_000;
            else scores[i] = historyScore[Move.from(m)][Move.to(m)];
        }
    }

    /** Selection sort step: bring the best remaining move to index i. */
    private static void pickNext(int[] moves, int[] scores, int i, int n) {
        int best = i;
        for (int j = i + 1; j < n; j++) if (scores[j] > scores[best]) best = j;
        int tm = moves[i];
        moves[i] = moves[best];
        moves[best] = tm;
        int ts = scores[i];
        scores[i] = scores[best];
        scores[best] = ts;
    }

    private static boolean hasNonPawnMaterial(Board b) {
        for (int s = 0; s < 128; s++) {
            if (!Board.onBoard(s)) continue;
            int p = b.sq[s];
            if (Integer.signum(p) == b.side && Math.abs(p) > Board.PAWN && Math.abs(p) < Board.KING) return true;
        }
        return false;
    }

    // ---- perft (move-generator verification) ------------------------------------------------
    public static long perft(Board b, int depth) {
        if (depth == 0) return 1;
        int[] moves = new int[256];
        int n = b.generate(moves, false);
        long total = 0;
        for (int i = 0; i < n; i++) {
            if (!b.makeMove(moves[i])) continue;
            total += depth == 1 ? 1 : perft(b, depth - 1);
            b.unmakeMove(moves[i]);
        }
        return total;
    }
}
