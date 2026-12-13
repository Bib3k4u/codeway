package com.codeway.interview;

import com.codeway.ai.AiClient;
import com.codeway.ai.InterviewQuota;
import com.codeway.auth.CurrentUser;
import com.codeway.runner.*;
import com.codeway.service.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The shared bank of interview problems. A problem is written by the model, then only stored once its reference solution passes
 * every test (and the starter does not), so a candidate is never graded against a broken problem. Picking prefers a stored problem
 * the learner has not seen; making a new one is single-flight per kind and runs on a small pool so it cannot flood the runner.
 */
@Service
public class InterviewProblemService {
    public static final int CONTENT_VERSION = 2;   // 2: problems are built around an angle (ProblemAngles); version 1 problems all looked alike and are no longer served
    private static final int MAX_TRIES = 5;
    private static final int MIN_HIDDEN_TESTS = 8;
    private static final long COOLDOWN_MS = 30_000;
    private static final long SLOW_REFERENCE_MS = 6_000;
    private static final Lang LANG = Lang.JAVA;
    private static final Pattern VAGUE_NAME = Pattern.compile("(?i)(unit )?test[ _-]*#?\\d*|case[ _-]*\\d+|check[ _-]*\\d*");

    /** Thrown while a problem is still being written: the caller tells the learner to wait a moment. */
    public static class Preparing extends RuntimeException {
        public Preparing() { super("A problem is being prepared", null, false, false); }
    }

    private final InterviewProblemRepo repo;
    private final CodeRunner runner;
    private final AiClient ai;
    private final InterviewQuota quota;
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(8),
            r -> { Thread t = new Thread(r, "interview-problems"); t.setDaemon(true); return t; });
    private final ConcurrentHashMap<String, CompletableFuture<InterviewProblem>> inflight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> failedAt = new ConcurrentHashMap<>();
    /** How many times writing a problem of a kind (topic and angle) failed since it last worked: a kind that keeps failing is tried less often. */
    private final ConcurrentHashMap<String, Integer> angleFailures = new ConcurrentHashMap<>();

    public InterviewProblemService(InterviewProblemRepo repo, CodeRunner runner, AiClient ai, InterviewQuota quota) {
        this.repo = repo; this.runner = runner; this.ai = ai; this.quota = quota;
    }

    static boolean current(InterviewProblem p) { return p.contentVersion != null && p.contentVersion >= CONTENT_VERSION; }

    /** Stored problems for a topic that are still served (the current generation rules). */
    List<InterviewProblem> bank(Topic topic, int difficulty) {
        return repo.findByTopicAndDifficultyAndValidatedTrue(topic.id, difficulty).stream().filter(InterviewProblemService::current).toList();
    }

    /**
     * An unseen stored problem of this topic and difficulty, else a newly made one (waiting up to {@code waitMs}; throws
     * {@link Preparing} if it is not ready yet), else the nearest stored problem the learner has not seen, else one they have.
     */
    public InterviewProblem pick(Long userId, Topic topic, int difficulty, Set<Long> seen, Set<Long> alreadyInThisInterview, long waitMs) {
        List<InterviewProblem> exact = bank(topic, difficulty);
        List<String> met = anglesMet(topic, seen);
        List<InterviewProblem> unseen = exact.stream().filter(p -> !seen.contains(p.id) && !alreadyInThisInterview.contains(p.id)).collect(Collectors.toCollection(ArrayList::new));
        Collections.shuffle(unseen);
        // a stored problem of a kind the learner has not met yet is served at once; one of a kind they know is only a fallback
        Optional<InterviewProblem> fresh = unseen.stream().filter(p -> p.angle == null || !met.contains(p.angle)).findFirst();
        if (fresh.isPresent()) return fresh.get();
        InterviewProblem made = null;
        if (ai != null && ai.isConfigured()) made = made(userId, topic, difficulty, exact, met, waitMs);
        if (made != null) return made;
        if (!unseen.isEmpty()) return unseen.get(0);
        // nothing new could be made (AI limit, busy, failing): the nearest difficulty the learner has not seen, then anything
        List<InterviewProblem> near = new ArrayList<>();
        for (int d = 1; d <= 3; d++) near.addAll(bank(topic, d));
        near.sort(Comparator.comparingInt(p -> Math.abs(p.difficulty - difficulty)));
        return near.stream().filter(p -> !seen.contains(p.id) && !alreadyInThisInterview.contains(p.id)).findFirst()
                .or(() -> near.stream().filter(p -> !alreadyInThisInterview.contains(p.id)).findFirst())
                .orElse(null);
    }

    /** The kinds of problem (angles) of this topic that the learner has already been asked. */
    private List<String> anglesMet(Topic topic, Set<Long> seen) {
        if (seen.isEmpty()) return List.of();
        return repo.findAllById(seen).stream().filter(p -> topic.id.equals(p.topic) && p.angle != null).map(p -> p.angle).toList();
    }

    /** The angle for the next problem of a topic: the least used in the bank, and not one the learner has met. */
    ProblemAngles.Angle nextAngle(Topic topic, Collection<String> met) {
        Map<String, Integer> used = new HashMap<>();
        for (InterviewProblem p : repo.findByTopicAndValidatedTrue(topic.id)) if (current(p) && p.angle != null) used.merge(p.angle, 1, Integer::sum);
        for (var a : ProblemAngles.of(topic)) { int failed = angleFailures.getOrDefault(topic.id + ":" + a.key(), 0); if (failed > 0) used.merge(a.key(), failed, Integer::sum); }
        return ProblemAngles.choose(topic, used, met, new Random());
    }

    private InterviewProblem made(Long userId, Topic topic, int difficulty, List<InterviewProblem> bank, Collection<String> met, long waitMs) {
        String key = topic.id + ":" + difficulty;
        return shared(key, userId, () -> generate(topic, difficulty, bank, nextAngle(topic, met)), waitMs);
    }

    /** Runs {@code job} once per key however many learners ask at once. */
    InterviewProblem shared(String key, Long userId, Supplier<InterviewProblem> job, long waitMs) {
        CompletableFuture<InterviewProblem> f = inflight.get(key);
        if (f == null) {
            Long t = failedAt.get(key);
            if (t != null && System.currentTimeMillis() - t < COOLDOWN_MS) return null;
            f = inflight.computeIfAbsent(key, k -> {
                CompletableFuture<InterviewProblem> cf = new CompletableFuture<>();
                try {
                    pool.execute(() -> {
                        InterviewProblem made = null;
                        try { made = CurrentUser.as(userId, job); }
                        catch (Throwable e) { System.err.println("[interview] job " + k + " crashed: " + e); }
                        if (made == null) failedAt.put(k, System.currentTimeMillis()); else failedAt.remove(k);
                        cf.complete(made);
                        inflight.remove(k, cf);
                    });
                } catch (RejectedExecutionException e) { cf.complete(null); }
                return cf;
            });
            if (f.isDone()) inflight.remove(key, f);
        }
        if (waitMs <= 0) return null;
        try { return f.get(waitMs, TimeUnit.MILLISECONDS); }
        catch (TimeoutException e) { throw new Preparing(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        catch (ExecutionException e) { return null; }
    }

    /** Starts making one problem in the background (no wait), if the interview AI allowance has room. */
    public void warm(Topic topic, int difficulty) {
        try {
            if (ai == null || !ai.isConfigured() || !quota.hasHeadroom(null, 12)) return;
            made(null, topic, difficulty, bank(topic, difficulty), List.of(), 0);
        } catch (Exception e) { System.err.println("[interview] warm skipped: " + e.getMessage()); }
    }

    /** Whether no problem is being written right now (so the warmer may start one). */
    boolean idle() { return inflight.isEmpty(); }

    // ---- generation ----
    InterviewProblem generate(Topic topic, int difficulty, List<InterviewProblem> bank, ProblemAngles.Angle angle) {
        // titles already used for this topic (any difficulty), newest first, so the model does not write the same thing again
        List<String> titles = new ArrayList<>(bank.stream().map(p -> p.title).toList());
        repo.findByTopicAndValidatedTrue(topic.id).stream().filter(InterviewProblemService::current).sorted(Comparator.comparing((InterviewProblem p) -> p.createdAt).reversed())
                .limit(30).map(p -> p.title).filter(t -> !titles.contains(t)).forEach(titles::add);
        String avoid = String.join("; ", titles);
        String setting = ProblemAngles.SETTINGS.get(new Random().nextInt(ProblemAngles.SETTINGS.size()));
        String feedback = "";
        for (int attempt = 1; attempt <= MAX_TRIES; attempt++) {
            try {
                String prompt = ProblemPrompts.user(topic, difficulty, avoid, ProblemPrompts.structureRule(topic), angle, setting) + feedback;
                String raw = ai.converse(quota, ai.model(), ProblemPrompts.SYSTEM, List.of(new AiClient.Msg("user", prompt)), true);
                InterviewProblem p = parse(raw, topic, difficulty);
                String problem = validate(p);
                if (problem == null) {
                    p.validated = true; p.contentVersion = CONTENT_VERSION; p.angle = angle == null ? null : angle.key();
                    if (angle != null) angleFailures.remove(topic.id + ":" + angle.key());
                    return repo.save(p);
                }
                System.err.println("[interview] problem " + topic.id + "/" + difficulty + " try " + attempt + " rejected: " + problem);
                feedback = "\n\nYour previous attempt was rejected: " + cut(problem, 1500) + "\nFix exactly that and return the complete JSON again.";
            } catch (AiClient.QuotaExceeded q) {
                return null;
            } catch (Exception e) {
                System.err.println("[interview] problem " + topic.id + "/" + difficulty + " try " + attempt + " failed: " + e.getMessage());
            }
        }
        if (angle != null) angleFailures.merge(topic.id + ":" + angle.key(), 1, Integer::sum);
        return null;
    }

    InterviewProblem parse(String raw, Topic topic, int difficulty) throws Exception {
        JsonNode n = Json.M.readTree(raw);
        InterviewProblem p = new InterviewProblem();
        p.topic = topic.id; p.difficulty = difficulty;
        p.title = n.path("title").asText().strip();
        p.statementMd = n.path("statementMd").asText().strip();
        p.expectedMinutes = Math.max(10, Math.min(50, n.path("expectedMinutes").asInt(difficulty * 12 + 5)));
        p.examplesJson = Json.write(Json.M.convertValue(n.path("examples"), List.class));
        p.starterFilesJson = Json.write(withImports(Json.M.convertValue(n.path("starterFiles"), Map.class)));
        p.referenceJson = Json.write(withImports(Json.M.convertValue(n.path("referenceSolution"), Map.class)));
        p.sampleTestsJson = Json.write(withImports(Map.of(LANG.testFile, n.path("sampleTests").asText())));
        p.hiddenTestsJson = Json.write(withImports(Map.of(LANG.testFile, n.path("hiddenTests").asText())));
        p.notesJson = Json.write(Json.M.convertValue(n.path("notes"), Map.class));
        if (p.title.isBlank() || p.statementMd.isBlank()) throw new IllegalStateException("missing title or statement");
        return p;
    }

    /** The model often forgets `import java.util.*;`: every source file gets it, which is harmless where it is not needed. */
    @SuppressWarnings("unchecked")
    static Map<String, String> withImports(Map<?, ?> files) {
        Map<String, String> out = new LinkedHashMap<>();
        files.forEach((k, v) -> {
            String src = String.valueOf(v);
            out.put(String.valueOf(k), src.contains("import java.util.*;") ? src : "import java.util.*;\n" + src);
        });
        return out;
    }

    /** Null when the problem can be served, else what is wrong with it (fed back to the model for the next try). */
    String validate(InterviewProblem p) {
        Map<String, String> starter = Json.files(p.starterFilesJson), ref = Json.files(p.referenceJson);
        Map<String, String> sample = Json.files(p.sampleTestsJson), hidden = Json.files(p.hiddenTestsJson);
        String sampleSrc = sample.get(LANG.testFile), hiddenSrc = hidden.get(LANG.testFile);
        if (sampleSrc == null || sampleSrc.isBlank() || hiddenSrc == null || hiddenSrc.isBlank()) return "sampleTests and hiddenTests must each be the text of " + LANG.testFile;
        if (!starter.containsKey("Solution.java") || !ref.containsKey("Solution.java")) return "starterFiles and referenceSolution must each include Solution.java";
        if (!starter.keySet().equals(ref.keySet())) return "starterFiles and referenceSolution must have the same file names";
        for (String f : starter.keySet()) {
            if (!LANG.fileName.matcher(f).matches()) return "bad file name " + f;
            if (f.equals(LANG.testFile) || f.toLowerCase(Locale.ROOT).startsWith("check.")) return "learner files must not include " + f;
        }
        for (String f : List.of("ListNode.java", "TreeNode.java"))
            if (starter.containsKey(f) && !starter.get(f).strip().equals(ref.get(f).strip())) return f + " must be identical in starterFiles and referenceSolution";
        int declaredSamples = count(sampleSrc), declaredHidden = count(hiddenSrc);
        if (declaredSamples < 2 || declaredSamples > 3) return "sampleTests must hold 2 or 3 tests written as Check.run(\"Example 1\", () -> ...), found " + declaredSamples;
        if (declaredHidden < MIN_HIDDEN_TESTS) return "hiddenTests must hold at least " + MIN_HIDDEN_TESTS + " tests written as Check.run(\"name\", () -> ...), found " + declaredHidden
                + ". Every check goes inside such a lambda";
        if (!hiddenSrc.contains("nanoTime") && !hiddenSrc.contains("currentTimeMillis")) return "hiddenTests need a large input that asserts it finished quickly (System.nanoTime())";
        if (!p.statementMd.toLowerCase(Locale.ROOT).contains("constraints")) return "statementMd needs a **Constraints** section with concrete bounds";
        if (Json.list(p.examplesJson).size() < 2) return "examples must hold 2 or 3 examples";
        JsonNode notes = Json.M.valueToTree(Json.any(p.notesJson));
        for (String k : List.of("approach", "optimalTime", "optimalSpace", "bruteForce"))
            if (notes == null || notes.path(k).asText().isBlank()) return "notes." + k + " is missing";
        for (String k : List.of("pitfalls", "followUps", "hints"))
            if (notes.path(k).size() < (k.equals("hints") ? 3 : 2)) return "notes." + k + " is too short";

        RunResult onSamples = runner.run(LANG.id, ref, sample, CodeRunner.Mode.TESTS);
        if (!onSamples.compiled()) return "reference does not compile: " + onSamples.diagnostics();
        RunResult good = runner.run(LANG.id, ref, hidden, CodeRunner.Mode.TESTS);
        if (!good.compiled()) return "reference does not compile with hiddenTests: " + good.diagnostics();
        if (good.total() < MIN_HIDDEN_TESTS) return "hiddenTests ran " + good.total() + " tests; stdout: " + cut(good.stdout(), 300) + " | stderr: " + cut(good.stderr(), 500);
        String disagreement = disagreement(onSamples, good);
        if (disagreement != null) return disagreement;
        if (good.timedOut() || good.millis() > SLOW_REFERENCE_MS) return "the reference is too slow (" + good.millis() + " ms): the large input must stay fast for the best solution";
        var names = good.tests().stream().map(RunResult.TestResult::name).toList();
        var vague = names.stream().filter(n -> VAGUE_NAME.matcher(n.trim()).matches()).toList();
        if (!vague.isEmpty()) return "test names must say in plain words what is checked, not " + vague;
        var sampleNames = onSamples.tests().stream().map(RunResult.TestResult::name).toList();
        if (!names.containsAll(sampleNames)) return "hiddenTests must include every sample test under the same name " + sampleNames;
        if (names.stream().distinct().count() != names.size()) return "test names must be unique";
        RunResult start = runner.run(LANG.id, starter, hidden, CodeRunner.Mode.TESTS);
        if (!start.compiled()) return "starter does not compile: " + start.diagnostics();
        if (start.allPassed()) return "starter already passes every test";
        if (start.passed() > start.total() / 2) return "starter passes most tests (" + start.passed() + " of " + start.total() + "): it must not solve the problem";
        p.testNamesJson = Json.write(names);
        p.sampleCount = declaredSamples;
        p.hiddenCount = names.size();
        return null;
    }

    /**
     * Why the reference fails, in a way that tells the model which side to fix. The non-example tests compare with a brute-force oracle, so when
     * only the hand-traced examples fail the reference is the one to trust; when an oracle test fails, the oracle and the reference disagree.
     */
    static String disagreement(RunResult onSamples, RunResult hidden) {
        var sampleNames = onSamples.tests().stream().map(RunResult.TestResult::name).collect(Collectors.toSet());
        var failedExamples = hidden.tests().stream().filter(t -> !t.passed() && sampleNames.contains(t.name())).toList();
        var failedOthers = hidden.tests().stream().filter(t -> !t.passed() && !sampleNames.contains(t.name())).toList();
        if (onSamples.allPassed() && failedExamples.isEmpty() && failedOthers.isEmpty()) return null;
        String err = hidden.stderr() == null ? "" : hidden.stderr().strip();
        String crash = err.isEmpty() ? "" : "program error: " + cut(err, 500) + " | ";
        if (failedOthers.isEmpty() && (!failedExamples.isEmpty() || !onSamples.allPassed()))
            return crash + "Only the example tests fail: " + describe(onSamples.allPassed() ? failedExamples : onSamples.tests().stream().filter(t -> !t.passed()).toList())
                    + ". Every test that compares with your brute-force oracle passes, so the reference solution agrees with the oracle and your HAND-TRACED example values are wrong. "
                    + "Re-trace each example step by step through the reference solution, and correct the examples (examples, sampleTests and hiddenTests must all agree).";
        return crash + "The reference solution and your brute-force oracle disagree: " + describe(failedOthers)
                + ". One of them is wrong. Re-read the problem statement, work out a tiny failing case by hand, and fix whichever is wrong (usually the reference's edge-case handling or the oracle's definition).";
    }

    private static String describe(List<RunResult.TestResult> tests) {
        return tests.stream().limit(6).map(t -> t.name() + " (" + t.message() + ")").toList().toString();
    }

    private static int count(String testSrc) { return testSrc.split(Pattern.quote(LANG.testCall), -1).length - 1; }

    private static String cut(String s, int max) { return s == null ? "" : s.length() > max ? s.substring(0, max) + "..." : s; }
}
