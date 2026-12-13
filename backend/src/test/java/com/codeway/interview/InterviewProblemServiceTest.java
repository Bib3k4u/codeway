package com.codeway.interview;

import com.codeway.ai.AiQuota;
import com.codeway.ai.InterviewQuota;
import com.codeway.runner.LocalRunner;
import com.codeway.service.Json;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** The checks a generated problem must pass before it is stored, run on a small hand-written problem with the real (local) runner. */
class InterviewProblemServiceTest {
    private final InterviewProblemService service = new InterviewProblemService(null, new LocalRunner(), null, new InterviewQuota(10, 10));

    static final String STARTER = "public class Solution { public int maxOf(int[] a) { return 0; } }";
    static final String REFERENCE = "public class Solution { public int maxOf(int[] a) { int m = Integer.MIN_VALUE; for (int x : a) m = Math.max(m, x); return m; } }";

    private static String tests(boolean includeExamples) {
        StringBuilder sb = new StringBuilder("public class TestMain { public static void main(String[] args) {\n");
        sb.append("Check.run(\"Example 1\", () -> Check.eq(9, new Solution().maxOf(new int[]{3, 9, 2})));\n");
        sb.append("Check.run(\"Example 2\", () -> Check.eq(-1, new Solution().maxOf(new int[]{-5, -1, -7})));\n");
        if (includeExamples) sb.append("Check.run(\"Example 3\", () -> Check.eq(4, new Solution().maxOf(new int[]{4})));\n");
        return sb.toString();
    }

    static String hidden() {
        return tests(false)
                + "Check.run(\"single element\", () -> Check.eq(4, new Solution().maxOf(new int[]{4})));\n"
                + "Check.run(\"all equal values\", () -> Check.eq(2, new Solution().maxOf(new int[]{2, 2, 2})));\n"
                + "Check.run(\"maximum at the start\", () -> Check.eq(8, new Solution().maxOf(new int[]{8, 1, 2})));\n"
                + "Check.run(\"maximum at the end\", () -> Check.eq(8, new Solution().maxOf(new int[]{1, 2, 8})));\n"
                + "Check.run(\"negative numbers only\", () -> Check.eq(-2, new Solution().maxOf(new int[]{-9, -2, -4})));\n"
                + "Check.run(\"zero among negatives\", () -> Check.eq(0, new Solution().maxOf(new int[]{-3, 0, -1})));\n"
                + "Check.run(\"large input is fast\", () -> { int[] a = new int[100000]; a[77777] = 5; long t = System.nanoTime();"
                + " int r = new Solution().maxOf(a); long ms = (System.nanoTime() - t) / 1_000_000; Check.eq(5, r); Check.isTrue(ms < 1500, \"too slow\"); });\n"
                + "}}";
    }

    static String samples() { return tests(false) + "}}"; }

    static InterviewProblem problem() {
        InterviewProblem p = new InterviewProblem();
        p.topic = Topic.ARRAYS_HASHING.id; p.difficulty = 1; p.title = "Tallest tower";
        p.statementMd = "Find the tallest.\n\n**Constraints**\n- 1 ≤ n ≤ 100000";
        p.examplesJson = Json.write(List.of(Map.of("input", "[3, 9, 2]", "output", "9"), Map.of("input", "[4]", "output", "4")));
        p.starterFilesJson = Json.write(Map.of("Solution.java", STARTER));
        p.referenceJson = Json.write(Map.of("Solution.java", REFERENCE));
        p.sampleTestsJson = Json.write(Map.of("TestMain.java", samples()));
        p.hiddenTestsJson = Json.write(Map.of("TestMain.java", hidden()));
        p.notesJson = Json.write(Map.of("approach", "one pass", "bruteForce", "sort", "optimalTime", "O(n)", "optimalSpace", "O(1)",
                "pitfalls", List.of("a", "b"), "followUps", List.of("a", "b"), "hints", List.of("a", "b", "c")));
        return p;
    }

    @Test void aCorrectProblemPassesAndRecordsItsTests() {
        InterviewProblem p = problem();
        assertNull(service.validate(p));
        assertEquals(2, p.sampleCount);
        assertEquals(9, p.hiddenCount);
        assertTrue(Json.strings(p.testNamesJson).contains("large input is fast"));
    }

    @Test void aWrongReferenceIsRejected() {
        InterviewProblem p = problem();
        p.referenceJson = Json.write(Map.of("Solution.java", REFERENCE.replace("Math.max(m, x)", "Math.min(m, x)")));
        assertTrue(service.validate(p).contains("disagree"), "a reference that disagrees with the oracle tests must not be stored");
    }

    @Test void whenOnlyTheHandTracedExamplesAreWrongTheFeedbackBlamesTheExamples() {
        InterviewProblem p = problem();
        // Example 1 claims 10, but the max of {3, 9, 2} is 9; every other test is right
        p.sampleTestsJson = Json.write(Map.of("TestMain.java", samples().replace("Check.eq(9,", "Check.eq(10,")));
        p.hiddenTestsJson = Json.write(Map.of("TestMain.java", hidden().replace("Check.eq(9,", "Check.eq(10,")));
        String why = service.validate(p);
        assertTrue(why.contains("Only the example tests fail"), why);
        assertTrue(why.contains("HAND-TRACED example values are wrong"));
    }

    @Test void aStarterThatAlreadySolvesItIsRejected() {
        InterviewProblem p = problem();
        p.starterFilesJson = Json.write(Map.of("Solution.java", REFERENCE));
        assertEquals("starter already passes every test", service.validate(p));
    }

    @Test void aSlowReferenceFailsTheLargeInputTest() {
        InterviewProblem p = problem();
        String slow = "public class Solution { public int maxOf(int[] a) { int m = Integer.MIN_VALUE; for (int i = 0; i < a.length; i++) for (int j = 0; j < a.length; j++) m = Math.max(m, a[i]); return m; } }";
        p.referenceJson = Json.write(Map.of("Solution.java", slow));
        assertNotNull(service.validate(p), "an O(n^2) reference is not the best solution and cannot be the answer key");
    }

    @Test void tooFewHiddenTestsAreRejected() {
        InterviewProblem p = problem();
        p.hiddenTestsJson = p.sampleTestsJson;
        assertTrue(service.validate(p).contains("at least 8"));
    }

    @Test void vagueTestNamesAreRejected() {
        InterviewProblem p = problem();
        p.hiddenTestsJson = Json.write(Map.of("TestMain.java", hidden().replace("single element", "test 1")));
        assertTrue(service.validate(p).contains("plain words"));
    }

    @Test void theStatementNeedsConstraints() {
        InterviewProblem p = problem();
        p.statementMd = "Find the tallest.";
        assertTrue(service.validate(p).contains("Constraints"));
    }

    @Test void theSampleTestsMustAppearInTheHiddenSet() {
        InterviewProblem p = problem();
        p.sampleTestsJson = Json.write(Map.of("TestMain.java", samples().replace("Example 2", "Example B")));
        assertTrue(service.validate(p).contains("every sample test"));
    }

    @Test void aMissingUtilImportIsAddedBecauseTheModelOftenForgetsIt() {
        var files = InterviewProblemService.withImports(Map.of("Solution.java", "public class Solution { List<Integer> a; }", "B.java", "import java.util.*;\nclass B {}"));
        assertTrue(files.get("Solution.java").startsWith("import java.util.*;"));
        assertEquals(1, files.get("B.java").split("import java.util", -1).length - 1, "never added twice");
    }

    @Test void theInterviewAllowanceIsSeparateFromTheSharedOne() {
        // two beans, one type: the shared cap must stay the primary one for hints and lessons
        assertTrue(AiQuota.class.isAnnotationPresent(org.springframework.context.annotation.Primary.class));
        assertNotSame(new AiQuota(1, 1), new InterviewQuota(1, 1));
        assertInstanceOf(AiQuota.class, new InterviewQuota(1, 1));
    }

    @Test void checkEqComparesArraysByTheirContents() {
        InterviewProblem p = problem();
        String starter = "public class Solution { public int[] doubled(int[] a) { return new int[0]; } public int[][] grid(int n) { return new int[0][]; } }";
        String reference = "public class Solution { public int[] doubled(int[] a) { int[] r = new int[a.length]; for (int i = 0; i < a.length; i++) r[i] = a[i] * 2; return r; }"
                + " public int[][] grid(int n) { int[][] g = new int[n][n]; for (int i = 0; i < n; i++) g[i][i] = 1; return g; } }";
        StringBuilder t = new StringBuilder("public class TestMain { public static void main(String[] args) {\n");
        t.append("Check.run(\"Example 1\", () -> Check.eq(new int[]{2, 4}, new Solution().doubled(new int[]{1, 2})));\n");
        t.append("Check.run(\"Example 2\", () -> Check.eq(new int[][]{{1, 0}, {0, 1}}, new Solution().grid(2)));\n");
        String samples = t + "}}";
        t.append("Check.run(\"empty input\", () -> Check.eq(new int[0], new Solution().doubled(new int[0])));\n");
        t.append("Check.run(\"single element\", () -> Check.eq(new int[]{6}, new Solution().doubled(new int[]{3})));\n");
        t.append("Check.run(\"negative values\", () -> Check.eq(new int[]{-2}, new Solution().doubled(new int[]{-1})));\n");
        t.append("Check.run(\"identity grid of one\", () -> Check.eq(new int[][]{{1}}, new Solution().grid(1)));\n");
        t.append("Check.run(\"identity grid of three\", () -> Check.eq(new int[][]{{1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, new Solution().grid(3)));\n");
        t.append("Check.run(\"zeros stay zeros\", () -> Check.eq(new int[]{0, 0}, new Solution().doubled(new int[]{0, 0})));\n");
        t.append("Check.run(\"large input is fast\", () -> { int[] a = new int[100000]; long t0 = System.nanoTime(); int[] r = new Solution().doubled(a);"
                + " long ms = (System.nanoTime() - t0) / 1_000_000; Check.eq(100000, r.length); Check.isTrue(ms < 1500, \"too slow\"); });\n");
        p.starterFilesJson = Json.write(Map.of("Solution.java", starter));
        p.referenceJson = Json.write(Map.of("Solution.java", reference));
        p.sampleTestsJson = Json.write(Map.of("TestMain.java", samples));
        p.hiddenTestsJson = Json.write(Map.of("TestMain.java", t + "}}"));
        assertNull(service.validate(p), "arrays compared with Check.eq must be compared by content");
    }
}
