package com.codeway.interview;

import org.junit.jupiter.api.Test;
import java.util.List;
import static com.codeway.interview.ScoreCalculator.*;
import static org.junit.jupiter.api.Assertions.*;

class ScoreCalculatorTest {
    private static final Judged FULL = new Judged(25, 15, 10, 10, 10);

    @Test void aPerfectInterviewScoresOneHundred() {
        assertEquals(100, score(true, 9, 9, 0, 600, 20, FULL).total());
    }

    @Test void theRubricWeightsAddUpToOneHundred() {
        assertEquals(100, CORRECTNESS + APPROACH + COMPLEXITY + QUALITY + UNDERSTANDING + COMMUNICATION);
    }

    @Test void eachHintCostsThreePointsUpToNine() {
        assertEquals(97, score(true, 9, 9, 1, 600, 20, FULL).total());
        assertEquals(91, score(true, 9, 9, 3, 600, 20, FULL).total());
        assertEquals(91, score(true, 9, 9, 7, 600, 20, FULL).total(), "the cost is capped");
    }

    @Test void solvingMuchLaterThanUsualCostsAFewPoints() {
        assertEquals(100, score(true, 9, 9, 0, 20 * 60, 20, FULL).total(), "within 1.2x of the usual time is free");
        assertEquals(98, score(true, 9, 9, 0, 28 * 60, 20, FULL).total());
        assertEquals(96, score(true, 9, 9, 0, 40 * 60, 20, FULL).total());
    }

    @Test void anUnsolvedProblemGetsPartialCorrectnessButNeverTheFullThirty() {
        assertEquals(24.0, correctness(false, 10, 10), "even every test but a late solve flag is capped at 80%");
        assertEquals(12.0, correctness(false, 5, 10));
        assertEquals(0, correctness(false, 0, 0));
        assertEquals(30, correctness(true, 10, 10));
    }

    @Test void judgedValuesCannotExceedTheirMaximum() {
        var j = Judged.clamp(99, 99, 99, 99, 99);
        assertEquals(new Judged(25, 15, 10, 10, 10), j);
        assertEquals(0, Judged.clamp(-5, -1, -1, -1, -1).approach());
        assertEquals(100, score(true, 9, 9, 0, 1, 20, j).total(), "a model that over-scores cannot push past 100");
    }

    @Test void theTotalNeverLeavesZeroToOneHundred() {
        assertEquals(0, score(false, 0, 9, 5, null, 20, new Judged(0, 0, 0, 0, 0)).total());
    }

    @Test void estimatesAreModestAndHigherWhenSolved() {
        var solved = estimate(true, 9, 9);
        var failed = estimate(false, 0, 9);
        assertTrue(solved.approach() > failed.approach());
        assertTrue(solved.approach() < APPROACH, "an estimate never gives full marks");
    }

    @Test void harderQuestionsCountMoreInTheOverallScore() {
        int plain = (100 + 40) / 2;
        assertTrue(overall(List.of(new int[]{100, 1}, new int[]{40, 3})) < plain, "the hard question, scored lower, pulls the total down");
        assertEquals(0, overall(List.of()));
    }

    @Test void verdictsFollowTheScore() {
        assertEquals("Strong hire", verdict(90));
        assertEquals("Hire", verdict(75));
        assertEquals("Borderline", verdict(60));
        assertEquals("Lean no hire", verdict(45));
        assertEquals("No hire", verdict(10));
    }

    @Test void topicScoresMoveTowardsRecentResultsAndGainConfidenceWithEvidence() {
        assertEquals(80.0, blend(0, 0, 80));
        assertEquals(68.0, blend(80, 1, 50));
        assertEquals("low", confidence(1));
        assertEquals("medium", confidence(2));
        assertEquals("high", confidence(5));
    }
}
