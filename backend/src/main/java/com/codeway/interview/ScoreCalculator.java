package com.codeway.interview;

/**
 * The arithmetic of a question's score, kept apart from the AI so it is exact and testable. Rubric (100): hidden-test correctness 30,
 * approach and reasoning 25, complexity analysis 15, code quality 10, understanding (clarifying questions) 10, communication 10.
 * Then hints and time adjust the total. The model only judges the five conversation dimensions; every number here is computed.
 */
public final class ScoreCalculator {
    private ScoreCalculator() {}

    public static final int CORRECTNESS = 30, APPROACH = 25, COMPLEXITY = 15, QUALITY = 10, UNDERSTANDING = 10, COMMUNICATION = 10;
    static final int HINT_COST = 3, MAX_HINT_COST = 9;

    /** What the model judged, already within each maximum. */
    public record Judged(double approach, double complexity, double quality, double understanding, double communication) {
        static Judged clamp(double a, double c, double q, double u, double m) {
            return new Judged(Math.max(0, Math.min(APPROACH, a)), Math.max(0, Math.min(COMPLEXITY, c)), Math.max(0, Math.min(QUALITY, q)),
                    Math.max(0, Math.min(UNDERSTANDING, u)), Math.max(0, Math.min(COMMUNICATION, m)));
        }
    }

    public record Breakdown(double correctness, double approach, double complexity, double quality, double understanding, double communication,
                            double hints, double time, int total) {}

    /** All tests passed is the full 30; otherwise partial credit up to 80% of it by the share passed (a program that runs but is wrong is not nothing). */
    static double correctness(boolean solved, int passed, int total) {
        if (solved) return CORRECTNESS;
        if (total <= 0) return 0;
        return Math.round(CORRECTNESS * 0.8 * passed / total * 10) / 10.0;
    }

    static double hintPenalty(int hints) { return -Math.min(MAX_HINT_COST, hints * HINT_COST); }

    /** Solving much later than the problem's usual time costs a little; an unsolved problem has no time penalty (it is already in the correctness). */
    static double timePenalty(boolean solved, Integer solvedAtSecond, int expectedMinutes) {
        if (!solved || solvedAtSecond == null || expectedMinutes <= 0) return 0;
        double ratio = solvedAtSecond / (expectedMinutes * 60.0);
        return ratio <= 1.2 ? 0 : ratio <= 1.6 ? -2 : -4;
    }

    public static Breakdown score(boolean solved, int passed, int total, int hints, Integer solvedAtSecond, int expectedMinutes, Judged j) {
        double correct = correctness(solved, passed, total);
        double h = hintPenalty(hints), t = timePenalty(solved, solvedAtSecond, expectedMinutes);
        double sum = correct + j.approach() + j.complexity() + j.quality() + j.understanding() + j.communication() + h + t;
        return new Breakdown(correct, j.approach(), j.complexity(), j.quality(), j.understanding(), j.communication(), h, t, (int) Math.round(Math.max(0, Math.min(100, sum))));
    }

    /** When no judgement is available the conversation dimensions are estimated from the outcome, and the report says so. */
    public static Judged estimate(boolean solved, int passed, int total) {
        double f = solved ? 0.6 : total > 0 ? 0.25 + 0.25 * passed / total : 0.2;
        return Judged.clamp(APPROACH * f, COMPLEXITY * f, QUALITY * f, UNDERSTANDING * f, COMMUNICATION * f);
    }

    /** Harder questions count more in the interview total. */
    public static double weight(int difficulty) { return difficulty <= 1 ? 1.0 : difficulty == 2 ? 1.25 : 1.5; }

    public static int overall(java.util.List<int[]> scoreAndDifficulty) {
        double sum = 0, w = 0;
        for (int[] sd : scoreAndDifficulty) { sum += sd[0] * weight(sd[1]); w += weight(sd[1]); }
        return w == 0 ? 0 : (int) Math.round(sum / w);
    }

    public static String verdict(int overall) {
        return overall >= 85 ? "Strong hire" : overall >= 70 ? "Hire" : overall >= 55 ? "Borderline" : overall >= 40 ? "Lean no hire" : "No hire";
    }

    /** New topic score: the first question sets it; later ones move it 40% of the way, so recent interviews count more than old ones. */
    public static double blend(double old, int samples, double latest) {
        return samples <= 0 ? latest : Math.round((old * 0.6 + latest * 0.4) * 10) / 10.0;
    }

    /** How much to trust a topic score. */
    public static String confidence(int samples) { return samples >= 5 ? "high" : samples >= 2 ? "medium" : "low"; }
}
