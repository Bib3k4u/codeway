package com.codeway.interview;

/** The instructions the model gets for writing an interview problem. Kept apart from the service so the rules read in one place. */
final class ProblemPrompts {
    private ProblemPrompts() {}

    static final String SYSTEM = "You are a senior engineer who writes coding-interview problems and their reference solutions for a "
            + "mock-interview platform. You reply with a single JSON object and nothing else.";

    static String difficultyRules(int difficulty) {
        return switch (difficulty) {
            case 1 -> "EASY: one core idea, solvable in about 15 minutes by someone who knows the pattern; a brute force is obvious and the optimal "
                    + "solution is one small step away (a map, a second pointer). Reference solution under 25 lines.";
            case 2 -> "MEDIUM: the pattern has to be recognised and applied with care (edge cases, a data-structure choice); about 25 minutes. "
                    + "Brute force is O(n^2) or worse and the optimal is O(n) or O(n log n). Reference solution under 45 lines.";
            default -> "HARD: needs a combination of ideas or a non-obvious state/ordering; about 40 minutes. Several tempting wrong approaches. "
                    + "Reference solution under 70 lines.";
        };
    }

    static String user(Topic topic, int difficulty, String avoid, String structure, ProblemAngles.Angle angle, String setting) {
        return """
                Write ONE original coding-interview problem in Java for the topic "%s" (%s).

                Difficulty: %s

                Kind of problem (required): %s
                Build the problem around exactly this kind of task, and use the input and output types it names; do NOT fall back to a plain int[] and a
                HashMap unless the kind says so. The learner has practised this topic many times, so it must feel clearly different from the usual
                "array of integers plus a frequency map" problem. For the story use this setting: %s (it is only wording; the task itself is what matters).

                Originality: invent a fresh scenario and wording. Do NOT copy or lightly rename a well-known LeetCode / textbook problem; the underlying
                technique may be standard, but the story, inputs and exact task must be your own, with a twist the classic form lacks
                (an extra condition, a different quantity to return, a constraint that rules out the usual shortcut). Avoid these titles already in the bank: %s

                The candidate writes a class `Solution` in Solution.java. Rules for the Java project:
                - Java 21, default package, no external libraries, no stdin, deterministic (no randomness without a fixed seed, no time-based results).
                - File names match [A-Za-z0-9_]+.java; one top-level public class per file, named like the file. Write explicit imports (for example `import java.util.*;`)
                  at the top of Solution.java and TestMain.java.
                - starterFiles holds Solution.java: the class with the exact public method signature and a body that compiles but does not solve it
                  (return a dummy value). Add a one-line comment only if it states the signature's meaning; no hints, no TODO list of steps.
                %s- referenceSolution has the same file names as starterFiles; its Solution.java is a correct, clean solution with the best known time complexity.
                - sampleTests and hiddenTests are each the full text of ONE file TestMain.java:
                  `public class TestMain { public static void main(String[] args) { ... } }`. Each test is `Check.run("plain-words name", () -> { ... });`
                  and every Check.eq / Check.isTrue / Check.throwsEx call goes INSIDE such a lambda. Check offers ONLY:
                  Check.eq(Object expected, Object actual), Check.eq(double expected, double actual, double eps), Check.isTrue(boolean cond, String message),
                  Check.throwsEx(SomeException.class, () -> { ... }). Do NOT define Check. Each Check.run creates its own `new Solution()` and inputs, so a test
                  that mutates its input cannot affect another. Check.eq compares arrays by their contents (int[], String[], and 2-D arrays too), and lists, sets and maps by value, so
                  pass the expected and actual objects to it directly.
                - sampleTests: exactly the 2 or 3 examples shown in the problem, named "Example 1", "Example 2"...
                - hiddenTests: those same examples (same names) plus at least 8 more tests named in plain words that say what is checked
                  ("empty input", "all equal values", "answer at the last position", "random small inputs agree with brute force"...).
                  YOU MAKE ARITHMETIC MISTAKES when working out expected values by hand, so NO test except the examples may contain a hand-written expected
                  value. Every other test, edge cases included ("empty input", "single element", "answer at the last position"...), builds its input and compares
                  the candidate's answer with `oracle(...)`, a deliberately simple, obviously correct brute-force method (private static, inside TestMain,
                  written independently of the reference solution): `Check.eq(oracle(input), new Solution().method(input))`. Use several hand-picked small inputs
                  and ONE test named "random small inputs agree with brute force" whose body loops over 200 inputs built from `new java.util.Random(7)` with small sizes
                  and value ranges (the loop goes inside that single Check.run; never call Check.run inside a loop).
                  The examples are the only hand-traced values: keep them tiny (at most 6 elements) so tracing them is easy, and trace them with care.
                  Include at least ONE large input (about 100,000 elements, built deterministically) whose answer is known by construction (for example all
                  equal values, or a pattern whose answer follows from the construction; never computed by the brute force) and whose check also asserts
                  the call finished quickly: measure with System.nanoTime() around the call and `Check.isTrue(ms < 1500, "too slow on 100,000 elements")`, so
                  a brute force that is O(n^2) fails. The reference must pass every test in well under a second.
                  A candidate will often write a recursive solution, so no input may force recursion deeper than 1,000 levels: for a grid or graph the large input is at most
                  about 250 x 250 or a bushy graph, never one long path or chain.
                - Counts and sums over the 100,000-element input can pass 2^31 (there are about 5 billion subarrays): make such results `long` in the signature and in
                  the tests, or design the large input so the answer stays small. Whatever the large test expects must be computed by construction, never guessed.
                - For problems with several valid answers, tests check a property (valid and optimal), never one specific answer. Prefer problems with a
                  single well-defined answer.
                - First, in the JSON key "workings", trace every example by hand step by step and state its answer. Only then write the tests: the examples'
                  expected values must be the ones you traced.

                statementMd is what the candidate reads, in Markdown, in this order: a short scenario (2 to 4 sentences), "**Task**" (what the method returns,
                exact signature in a code block), and "**Constraints**" (bullets with concrete bounds on sizes and values, what may be empty, whether input is
                sorted, whether duplicates exist). Do not put examples or hints in statementMd; examples go in `examples`.
                examples: 2 or 3 objects {"input": "...", "output": "...", "explanation": "one sentence"} in plain text, matching sampleTests.
                notes (interviewer only, never shown to the candidate): approach (the intended solution in 2 to 4 sentences), bruteForce (the naive approach
                and its cost), optimalTime, optimalSpace (like "O(n)"), pitfalls (3 to 5 mistakes candidates make), followUps (2 or 3 follow-up questions an
                interviewer would ask, e.g. a variation or a constraint change), hints (exactly 3 progressively stronger hints that never state the algorithm
                until the third).

                JSON shape:
                {
                  "workings": "step-by-step trace of each example",
                  "title": "short, specific, not a spoiler",
                  "expectedMinutes": 15,
                  "statementMd": "...",
                  "examples": [{"input": "...", "output": "...", "explanation": "..."}],
                  "starterFiles": {"Solution.java": "..."},
                  "referenceSolution": {"Solution.java": "..."},
                  "sampleTests": "full text of TestMain.java",
                  "hiddenTests": "full text of TestMain.java",
                  "notes": {"approach": "...", "bruteForce": "...", "optimalTime": "O(n)", "optimalSpace": "O(1)",
                            "pitfalls": ["..."], "followUps": ["..."], "hints": ["...", "...", "..."]}
                }
                """.formatted(topic.label, topic.covers, difficultyRules(difficulty), angle == null ? "any typical task of the topic" : angle.brief(),
                        setting, avoid.isBlank() ? "none yet" : avoid, structure);
    }

    /** Extra rule for topics whose inputs are linked lists or trees: the node class ships with the starter, so tests and candidate agree on it. */
    static String structureRule(Topic topic) {
        if (topic == Topic.LINKED_LIST)
            return "- This topic uses linked lists: add ListNode.java (`public class ListNode { public int val; public ListNode next; public ListNode(int val) { this.val = val; } }`) "
                    + "to BOTH starterFiles and referenceSolution, identical in both. Tests build lists with small private static helpers inside TestMain. A candidate may"
                    + " solve it recursively, so the large input must be about 20,000 nodes at most unless the problem forbids recursion by its constraints.\n                ";
        if (topic == Topic.TREES)
            return "- This topic uses binary trees: add TreeNode.java (`public class TreeNode { public int val; public TreeNode left, right; public TreeNode(int val) { this.val = val; } }`) "
                    + "to BOTH starterFiles and referenceSolution, identical in both. Tests build trees with small private static helpers inside TestMain. A candidate will"
                    + " write a recursive solution, so no test tree may be deeper than 1,000 levels: the large input must be a balanced or bushy tree (about 100,000 nodes, depth under 40), never a long chain.\n                ";
        return "";
    }
}
