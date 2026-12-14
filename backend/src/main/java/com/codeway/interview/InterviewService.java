package com.codeway.interview;

import com.codeway.runner.CodeRunner;
import com.codeway.runner.Lang;
import com.codeway.runner.RunResult;
import com.codeway.service.Json;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The life of a mock interview: plan, clock, questions, runs and submits, the conversation, and the end. The server owns the clock and
 * every score input, so a refreshed or tampered browser changes nothing. One interview per learner at a time, two per UTC day.
 */
@Service
public class InterviewService {
    public static final List<InterviewViews.Preset> PRESETS = List.of(
            new InterviewViews.Preset(30, 1), new InterviewViews.Preset(45, 2), new InterviewViews.Preset(60, 3), new InterviewViews.Preset(90, 3));
    private static final Map<Integer, int[]> DIFFICULTIES = Map.of(30, new int[]{2}, 45, new int[]{1, 2}, 60, new int[]{1, 2, 2}, 90, new int[]{1, 2, 3});
    static final long GRACE_SECONDS = 5;
    static final long PICK_WAIT_MS = 20_000;
    private static final int MAX_CODE_CHARS = 60_000;
    private static final int MAX_FILES = 6;
    private static final int MAX_MESSAGE_CHARS = 4_000;
    private static final int MAX_SUBMITS_PER_QUESTION = 8;
    private static final int MAX_NOTE_BLOCKS = 40, MAX_NOTE_REPLIES = 120, MAX_BLOCK_CHARS = 4_000, MAX_REPLY_CHARS = 1_500;
    private static final Lang LANG = Lang.JAVA;

    private final InterviewSessionRepo sessions;
    private final InterviewQuestionRepo questions;
    private final InterviewMessageRepo messages;
    private final InterviewSnapshotRepo snapshots;
    private final InterviewNoteRepo notes;
    private final InterviewProblemRepo problems;
    private final InterviewProblemService bank;
    private final InterviewerService interviewer;
    private final InterviewReportService reports;
    private final CodeRunner runner;
    private final Clock clock;
    private final int perDay;
    private final Object[] locks = new Object[64];

    @org.springframework.beans.factory.annotation.Autowired
    public InterviewService(InterviewSessionRepo sessions, InterviewQuestionRepo questions, InterviewMessageRepo messages, InterviewSnapshotRepo snapshots,
                            InterviewNoteRepo notes, InterviewProblemRepo problems, InterviewProblemService bank, InterviewerService interviewer, InterviewReportService reports,
                            CodeRunner runner, @Value("${codeway.interview.per-day:3}") int perDay) {
        this(sessions, questions, messages, snapshots, notes, problems, bank, interviewer, reports, runner, perDay, Clock.systemUTC());
    }

    InterviewService(InterviewSessionRepo sessions, InterviewQuestionRepo questions, InterviewMessageRepo messages, InterviewSnapshotRepo snapshots, InterviewNoteRepo notes,
                     InterviewProblemRepo problems, InterviewProblemService bank, InterviewerService interviewer, InterviewReportService reports, CodeRunner runner, int perDay, Clock clock) {
        this.sessions = sessions; this.questions = questions; this.messages = messages; this.snapshots = snapshots; this.notes = notes; this.problems = problems;
        this.bank = bank; this.interviewer = interviewer; this.reports = reports; this.runner = runner; this.perDay = perDay; this.clock = clock;
        for (int i = 0; i < locks.length; i++) locks[i] = new Object();
    }

    private Object lock(Long id) { return locks[(int) (id % locks.length)]; }
    private Instant now() { return clock.instant(); }

    private static ResponseStatusException fail(HttpStatus s, String m) { return new ResponseStatusException(s, m); }

    // ---- catalog ----
    public InterviewViews.Catalog catalog(Long userId) {
        var topics = new ArrayList<Map<String, String>>();
        topics.add(Map.of("id", "mixed", "label", "Mixed topics", "covers", "a different pattern for each question"));
        for (Topic t : Topic.values()) topics.add(Map.of("id", t.id, "label", t.label, "covers", t.covers));
        var active = sessions.findFirstByUserIdAndStatusInOrderByCreatedAtDesc(userId, List.of(InterviewSession.PREPARING, InterviewSession.ACTIVE));
        return new InterviewViews.Catalog(topics, PRESETS, new InterviewViews.Allowance(usedToday(userId), perDay), active.map(s -> s.id).orElse(null));
    }

    private int usedToday(Long userId) {
        Instant dayStart = LocalDate.now(clock.withZone(ZoneOffset.UTC)).atStartOfDay().toInstant(ZoneOffset.UTC);
        return (int) sessions.countByUserIdAndCreatedAtGreaterThanEqualAndStatusNot(userId, dayStart, InterviewSession.CANCELLED);
    }

    // ---- start ----
    /** Starts an interview, or returns the one already under way (so a retry after a slow response does not use the allowance twice). */
    public InterviewSession start(Long userId, String mode, String topicId, int minutes) {
        var existing = sessions.findFirstByUserIdAndStatusInOrderByCreatedAtDesc(userId, List.of(InterviewSession.PREPARING, InterviewSession.ACTIVE));
        if (existing.isPresent()) {
            InterviewSession s = existing.get();
            if (s.status.equals(InterviewSession.ACTIVE) && expired(s)) finish(s, "timeout");
            else return s;
        }
        int[] difficulties = DIFFICULTIES.get(minutes);
        if (difficulties == null) throw fail(HttpStatus.BAD_REQUEST, "Pick 30, 45, 60 or 90 minutes.");
        boolean topicMode = "topic".equals(mode);
        Topic topic = null;
        if (topicMode) topic = Topic.find(topicId == null ? "" : topicId).orElseThrow(() -> fail(HttpStatus.BAD_REQUEST, "Pick a topic."));
        else if (!"mixed".equals(mode)) throw fail(HttpStatus.BAD_REQUEST, "Pick mixed topics or one topic.");
        if (usedToday(userId) >= perDay)
            throw fail(HttpStatus.TOO_MANY_REQUESTS, "You've used your " + perDay + " mock interviews for today. They reset at midnight UTC.");

        InterviewSession s = new InterviewSession();
        s.userId = userId; s.mode = topicMode ? "topic" : "mixed"; s.topic = topic == null ? null : topic.id; s.durationMin = minutes;
        s.planJson = Json.write(plan(topic, difficulties, seenTopics(userId)));
        s.createdAt = now();
        return sessions.save(s);
    }

    /** One entry per question: the topic (random and distinct in a mixed interview, favouring ones the learner has not been asked) and its difficulty. */
    static List<Map<String, Object>> plan(Topic topic, int[] difficulties, Map<String, Integer> seen) {
        List<Topic> pool = new ArrayList<>(Arrays.asList(Topic.values()));
        Collections.shuffle(pool);
        pool.sort(Comparator.comparingInt(t -> seen.getOrDefault(t.id, 0)));   // stable: unseen topics first, ties stay shuffled
        List<Map<String, Object>> plan = new ArrayList<>();
        for (int i = 0; i < difficulties.length; i++)
            plan.add(Map.of("topic", topic != null ? topic.id : pool.get(i % pool.size()).id, "difficulty", difficulties[i]));
        return plan;
    }

    private Map<String, Integer> seenTopics(Long userId) {
        Map<String, Integer> seen = new HashMap<>();
        for (InterviewQuestion q : questions.findByUserId(userId)) seen.merge(q.topic, 1, Integer::sum);
        return seen;
    }

    // ---- reading ----
    public InterviewViews.Session view(Long userId, Long id) {
        InterviewSession s = owned(userId, id);
        synchronized (lock(id)) {
            s = sessions.findById(id).orElseThrow();
            if (s.status.equals(InterviewSession.PREPARING)) prepare(s);
            else if (s.status.equals(InterviewSession.ACTIVE)) { if (expired(s)) finish(s, "timeout"); else checkIns(s); }
            else if (s.status.equals(InterviewSession.COMPLETED) && s.reportJson == null) reports.schedule(s.id);   // e.g. the server restarted before it was written
            return render(s);
        }
    }

    /** The words of one of Sam's lines in the learner's own interview (what the voice speaks; the client never sends the text). */
    public String interviewerLine(Long userId, Long id, Long messageId) {
        owned(userId, id);
        return messages.findById(messageId).filter(m -> id.equals(m.sessionId) && InterviewMessage.INTERVIEWER.equals(m.role)).map(m -> m.content)
                .orElseThrow(() -> fail(HttpStatus.NOT_FOUND, "Message not found."));
    }

    private InterviewSession owned(Long userId, Long id) {
        return sessions.findById(id).filter(s -> s.userId.equals(userId)).orElseThrow(() -> fail(HttpStatus.NOT_FOUND, "Interview not found."));
    }

    private boolean expired(InterviewSession s) { return s.deadlineAt != null && now().isAfter(s.deadlineAt); }

    private long secondsLeft(InterviewSession s) {
        return s.deadlineAt == null ? s.durationMin * 60L : Math.max(0, Duration.between(now(), s.deadlineAt).getSeconds());
    }

    // ---- preparing and moving between questions ----
    private List<Map<String, Object>> planOf(InterviewSession s) {
        return Json.M.convertValue(Json.any(s.planJson), new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() {});
    }

    /** Gets the first problem ready (writing one can take a minute), then starts the clock. Called on each poll until it succeeds. */
    private void prepare(InterviewSession s) {
        try {
            if (assign(s, 0, PICK_WAIT_MS) == null) {
                s.status = InterviewSession.CANCELLED; s.endReason = "no problem could be prepared"; s.endedAt = now();   // does not use up the day's allowance
                sessions.save(s);
                return;
            }
        } catch (InterviewProblemService.Preparing p) { return; }
        s.status = InterviewSession.ACTIVE; s.startedAt = now(); s.deadlineAt = s.startedAt.plusSeconds(s.durationMin * 60L);
        sessions.save(s);
        for (int i = 1; i < planOf(s).size(); i++) {
            var step = planOf(s).get(i);
            Topic.find((String) step.get("topic")).ifPresent(t -> bank.warm(t, (Integer) step.get("difficulty")));
        }
    }

    /** Picks the problem for question {@code idx} and records it. Null when none exists at all. */
    private InterviewQuestion assign(InterviewSession s, int idx, long waitMs) {
        var step = planOf(s).get(idx);
        Topic topic = Topic.find((String) step.get("topic")).orElseThrow();
        int difficulty = (Integer) step.get("difficulty");
        Set<Long> seen = questions.findByUserId(s.userId).stream().map(q -> q.problemId).collect(Collectors.toSet());
        Set<Long> inThis = questions.findBySessionIdOrderByIdx(s.id).stream().map(q -> q.problemId).collect(Collectors.toSet());
        InterviewProblem p = bank.pick(s.userId, topic, difficulty, seen, inThis, waitMs);
        if (p == null) return null;
        InterviewQuestion q = new InterviewQuestion();
        q.sessionId = s.id; q.userId = s.userId; q.idx = idx; q.problemId = p.id; q.topic = p.topic; q.difficulty = p.difficulty; q.startedAt = now(); q.enteredAt = q.startedAt;
        q.filesJson = p.starterFilesJson;
        q = questions.save(q);
        say(s, q, InterviewMessage.INTERVIEWER, "intro", idx == 0
                ? "Hi, I'm Sam. Thanks for joining. We have " + s.durationMin + " minutes. Here's your first problem: " + p.title
                + ". Read it through, ask me anything that isn't clear, and before you write code, tell me how you'd approach it."
                : "Let's move on to the next problem: " + p.title + ". Same as before: read it, ask your questions, and walk me through your approach first.", false);
        return q;
    }

    private InterviewQuestion currentQuestion(InterviewSession s) {
        return questions.findBySessionIdOrderByIdx(s.id).stream().filter(q -> q.idx == s.currentIndex).findFirst().orElseThrow();
    }

    /** The end of a visit to a problem: its time so far is kept, and the clock on it stops until the candidate comes back. */
    private void leave(InterviewQuestion q) {
        q.spentSeconds = q.spent(now()); q.enteredAt = null;
        questions.save(q);
    }

    /** Makes {@code to} the problem being worked on. The interviewer is told, so it never mixes up which problem a message is about. */
    private void moveTo(InterviewSession s, InterviewQuestion from, InterviewQuestion to) {
        leave(from);
        to.enteredAt = now(); to.finishedAt = null;
        questions.save(to);
        s.currentIndex = to.idx;
        sessions.save(s);
        say(s, to, InterviewMessage.EVENT, "switch", "The candidate switched to problem " + (to.idx + 1) + " of " + planOf(s).size() + ": " + problem(to).title, false);
    }

    /** Moves on to the next problem (one already opened earlier, or a new one); after the last one, or when none can be prepared, the interview ends. */
    public InterviewViews.Session next(Long userId, Long id) {
        owned(userId, id);
        synchronized (lock(id)) {
            InterviewSession s = sessions.findById(id).orElseThrow();
            requireActive(s);
            InterviewQuestion q = currentQuestion(s);
            int idx = s.currentIndex + 1;
            if (idx >= planOf(s).size()) { finish(s, "finished"); return render(s); }
            Optional<InterviewQuestion> opened = questions.findBySessionIdOrderByIdx(s.id).stream().filter(x -> x.idx == idx).findFirst();
            if (opened.isPresent()) { moveTo(s, q, opened.get()); return render(s); }
            InterviewQuestion made;
            try { made = assign(s, idx, PICK_WAIT_MS); }
            catch (InterviewProblemService.Preparing p) { throw fail(HttpStatus.ACCEPTED, "The next problem is still being prepared. Try again in a moment."); }
            if (made == null) { finish(s, "finished"); return render(s); }
            leave(q);
            s.currentIndex = idx;
            sessions.save(s);
            return render(s);
        }
    }

    /** Goes to a problem that has already been opened, keeping the code of the one being left. */
    public InterviewViews.Session switchTo(Long userId, Long id, int index, Map<String, String> files) {
        owned(userId, id);
        synchronized (lock(id)) {
            InterviewSession s = sessions.findById(id).orElseThrow();
            requireActive(s);
            InterviewQuestion from = currentQuestion(s);
            if (index == from.idx) return render(s);
            InterviewQuestion to = questions.findBySessionIdOrderByIdx(s.id).stream().filter(x -> x.idx == index).findFirst()
                    .orElseThrow(() -> fail(HttpStatus.BAD_REQUEST, "That problem has not been opened yet. Use Next question to reach it."));
            if (files != null) from.filesJson = Json.write(sanitize(problem(from), files));
            moveTo(s, from, to);
            return render(s);
        }
    }

    public InterviewViews.Session end(Long userId, Long id) {
        owned(userId, id);
        synchronized (lock(id)) {
            InterviewSession s = sessions.findById(id).orElseThrow();
            if (s.status.equals(InterviewSession.ACTIVE)) finish(s, expired(s) ? "timeout" : "ended");
            else if (s.status.equals(InterviewSession.PREPARING)) { s.status = InterviewSession.CANCELLED; s.endedAt = now(); s.endReason = "cancelled"; sessions.save(s); }
            return render(s);
        }
    }

    /** Ends the interview. The report is built from what is stored, so it can be made again if it fails. */
    void finish(InterviewSession s, String reason) {
        if (!s.status.equals(InterviewSession.ACTIVE)) return;
        questions.findBySessionIdOrderByIdx(s.id).forEach(q -> { if (q.enteredAt != null) q.spentSeconds = q.spent(now()); q.enteredAt = null; if (q.finishedAt == null) q.finishedAt = now(); questions.save(q); });
        s.status = InterviewSession.COMPLETED; s.endReason = reason; s.endedAt = now();
        sessions.save(s);
        reports.schedule(s.id);
    }

    private void requireActive(InterviewSession s) {
        if (!s.status.equals(InterviewSession.ACTIVE)) throw fail(HttpStatus.CONFLICT, "This interview has ended.");
        if (now().isAfter(s.deadlineAt.plusSeconds(GRACE_SECONDS))) { finish(s, "timeout"); throw fail(HttpStatus.CONFLICT, "Time is up. This interview has ended."); }
    }

    /** The halfway and five-minutes-left check-ins a real interviewer makes; written once each, without an AI call. */
    private void checkIns(InterviewSession s) {
        long left = secondsLeft(s), total = s.durationMin * 60L;
        if (!s.halfwayNoted && left <= total / 2) {
            s.halfwayNoted = true; sessions.save(s);
            say(s, currentQuestion(s), InterviewMessage.INTERVIEWER, "checkin", "We're about halfway through the time. Where are you on this one?", false);
        }
        if (!s.fiveMinutesNoted && left <= 300 && total > 600) {
            s.fiveMinutesNoted = true; sessions.save(s);
            say(s, currentQuestion(s), InterviewMessage.INTERVIEWER, "checkin", "About five minutes left. Let's make sure you have something working, even if it isn't perfect.", false);
        }
    }

    private InterviewMessage say(InterviewSession s, InterviewQuestion q, String role, String kind, String text, boolean spoken) {
        InterviewMessage m = new InterviewMessage();
        m.sessionId = s.id; m.questionId = q == null ? null : q.id; m.role = role; m.kind = kind; m.content = text; m.spoken = spoken; m.createdAt = now();
        return messages.save(m);
    }

    // ---- code ----
    /** The candidate's files, limited to the ones the problem starts with; the provided helper classes (ListNode, TreeNode) are always the originals. */
    Map<String, String> sanitize(InterviewProblem p, Map<String, String> files) {
        Map<String, String> starter = Json.files(p.starterFilesJson);
        if (files == null) return starter;
        if (files.size() > MAX_FILES) throw fail(HttpStatus.BAD_REQUEST, "Too many files.");
        int chars = files.values().stream().mapToInt(v -> v == null ? 0 : v.length()).sum();
        if (chars > MAX_CODE_CHARS) throw fail(HttpStatus.PAYLOAD_TOO_LARGE, "That is too much code for an interview.");
        Map<String, String> out = new LinkedHashMap<>(starter);
        out.put("Solution.java", files.getOrDefault("Solution.java", starter.get("Solution.java")));
        return out;
    }

    public void saveCode(Long userId, Long id, Map<String, String> files) {
        owned(userId, id);
        synchronized (lock(id)) {
            InterviewSession s = sessions.findById(id).orElseThrow();
            requireActive(s);
            InterviewQuestion q = currentQuestion(s);
            q.filesJson = Json.write(sanitize(problem(q), files));
            questions.save(q);
        }
    }

    private InterviewProblem problem(InterviewQuestion q) { return problems.findById(q.problemId).orElseThrow(); }

    /** Run: the sample tests. The candidate sees every sample's name and message and anything their program printed. */
    public Map<String, Object> run(Long userId, Long id, Map<String, String> files) {
        owned(userId, id);
        InterviewSession s; InterviewQuestion q; InterviewProblem p; Map<String, String> code;
        synchronized (lock(id)) {
            s = sessions.findById(id).orElseThrow(); requireActive(s);
            q = currentQuestion(s); p = problem(q); code = sanitize(p, files);
            q.filesJson = Json.write(code); q.runs++; questions.save(q);
        }
        RunResult r = runner.run(LANG.id, code, Json.files(p.sampleTestsJson), CodeRunner.Mode.TESTS);
        Map<String, Object> view = runView(r, true);
        synchronized (lock(id)) {
            q = questions.findById(q.id).orElseThrow();
            q.lastRunJson = Json.write(view); questions.save(q);
            snapshot(q, "run", code, "Run: " + r.passed() + " of " + r.total() + " sample tests passed");
            s = sessions.findById(id).orElseThrow();
            say(s, q, InterviewMessage.EVENT, "run", view.get("summary").toString(), false);
        }
        return view;
    }

    private static final int MAX_CUSTOM_CHARS = 3_000;

    /**
     * Custom input: the candidate's own call, run against their code. A single expression (like {@code new Solution().f(new int[]{1, 2}, 3)})
     * has its value printed; anything with several statements runs as written, and prints what it prints. Not graded and not recorded.
     */
    public Map<String, Object> custom(Long userId, Long id, Map<String, String> files, String snippet) {
        owned(userId, id);
        String code = snippet == null ? "" : snippet.strip();
        if (code.isEmpty()) throw fail(HttpStatus.BAD_REQUEST, "Write a call to try, like new Solution().method(...).");
        if (code.length() > MAX_CUSTOM_CHARS) throw fail(HttpStatus.PAYLOAD_TOO_LARGE, "That is too long for a custom input.");
        Map<String, String> project;
        synchronized (lock(id)) {
            InterviewSession s = sessions.findById(id).orElseThrow(); requireActive(s);
            project = new LinkedHashMap<>(sanitize(problem(currentQuestion(s)), files));
        }
        project.put("Main.java", customMain(code));
        RunResult r = runner.run(LANG.id, project, Map.of(), CodeRunner.Mode.MAIN);
        List<Map<String, Object>> diags = new ArrayList<>();
        for (var d : r.diagnostics()) {
            boolean mine = "Main.java".equals(d.file());
            diags.add(Map.of("file", mine ? "" : String.valueOf(d.file()), "line", mine ? 0 : d.line(), "severity", d.severity() == null ? "error" : d.severity(), "message", d.message()));
            if (diags.size() >= 8) break;
        }
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("compiled", r.compiled()); v.put("diagnostics", diags); v.put("stdout", cap(r.stdout(), 4000)); v.put("stderr", cap(r.stderr(), 2000));
        v.put("timedOut", r.timedOut());
        return v;
    }

    /** The program that runs a custom input: one expression is printed (arrays readably), several statements run as they are. */
    static String customMain(String snippet) {
        String s = snippet.strip();
        boolean expression = !s.contains("\n") && (s.indexOf(';') < 0 || s.indexOf(';') == s.length() - 1);
        String body = expression ? "System.out.println(show(" + (s.endsWith(";") ? s.substring(0, s.length() - 1) : s) + "));" : s;
        return "import java.util.*;\n"
                + "public class Main {\n"
                + "    static String show(Object o) {\n"
                + "        if (o == null) return \"null\";\n"
                + "        if (o instanceof Object[] a) return Arrays.deepToString(a);\n"
                + "        if (o.getClass().isArray()) { StringBuilder sb = new StringBuilder(\"[\"); int n = java.lang.reflect.Array.getLength(o);\n"
                + "            for (int i = 0; i < n; i++) { if (i > 0) sb.append(\", \"); sb.append(java.lang.reflect.Array.get(o, i)); } return sb.append(\"]\").toString(); }\n"
                + "        return String.valueOf(o);\n"
                + "    }\n"
                + "    public static void main(String[] args) throws Throwable {\n"
                + body + "\n"
                + "    }\n"
                + "}\n";
    }

    /** Submit: the hidden tests. The candidate learns how many passed and whether it was too slow, never the inputs or expected values. */
    public Map<String, Object> submit(Long userId, Long id, Map<String, String> files) {
        owned(userId, id);
        InterviewSession s; InterviewQuestion q; InterviewProblem p; Map<String, String> code;
        synchronized (lock(id)) {
            s = sessions.findById(id).orElseThrow(); requireActive(s);
            q = currentQuestion(s); p = problem(q);
            if (q.submits >= MAX_SUBMITS_PER_QUESTION) throw fail(HttpStatus.TOO_MANY_REQUESTS, "That's the most submissions for one question. Move on to the next one.");
            code = sanitize(p, files);
            q.filesJson = Json.write(code); q.submits++; questions.save(q);
        }
        RunResult r = runner.run(LANG.id, code, Json.files(p.hiddenTestsJson), CodeRunner.Mode.TESTS);
        Set<String> sampleNames = new HashSet<>(Json.strings(p.testNamesJson).subList(0, Math.min(p.sampleCount, Json.strings(p.testNamesJson).size())));
        Map<String, Object> view = submitView(r, sampleNames);
        synchronized (lock(id)) {
            q = questions.findById(q.id).orElseThrow();
            boolean all = r.allPassed();
            q.lastRunJson = Json.write(view);
            q.lastSubmitJson = Json.write(Map.of("compiled", r.compiled(), "passed", r.passed(), "total", r.total(), "timedOut", r.timedOut(),
                    "failed", r.tests().stream().filter(t -> !t.passed()).map(RunResult.TestResult::name).toList()));
            if (r.compiled() && (r.passed() > q.testsPassed || q.testsTotal == 0)) { q.testsPassed = r.passed(); q.testsTotal = r.total(); }
            if (all && !q.solved) { q.solved = true; q.solvedAtSecond = q.spent(now()); q.solvedAt = now(); }
            questions.save(q);
            snapshot(q, "submit", code, "Submit: " + view.get("summary"));
            s = sessions.findById(id).orElseThrow();
            say(s, q, InterviewMessage.EVENT, "submit", "Submit: " + view.get("summary"), false);
        }
        return view;
    }

    static Map<String, Object> runView(RunResult r, boolean samples) {
        List<Map<String, Object>> tests = new ArrayList<>();
        for (var t : r.tests()) tests.add(Map.of("name", t.name(), "passed", t.passed(), "message", t.passed() ? "" : String.valueOf(t.message())));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("compiled", r.compiled());
        v.put("diagnostics", diagnostics(r));
        v.put("stdout", cap(r.stdout(), 3000));
        v.put("stderr", cap(r.stderr(), 1500));
        v.put("timedOut", r.timedOut());
        v.put("passed", r.passed());
        v.put("total", r.total());
        v.put("tests", tests);
        v.put("failed", r.tests().stream().filter(t -> !t.passed()).map(RunResult.TestResult::name).toList());
        v.put("summary", !r.compiled() ? "Did not compile" : r.timedOut() ? "Timed out" : r.total() == 0 ? "The program crashed before any test ran"
                : "Run: " + r.passed() + " of " + r.total() + " sample tests passed");
        return v;
    }

    static Map<String, Object> submitView(RunResult r, Set<String> sampleNames) {
        List<Map<String, Object>> failed = new ArrayList<>();
        int hiddenNo = 0;
        for (var t : r.tests()) {
            if (t.passed()) continue;
            boolean sample = sampleNames.contains(t.name());
            String msg = String.valueOf(t.message());
            failed.add(Map.of("name", sample ? t.name() : "Hidden test " + (++hiddenNo),
                    "reason", msg.contains("too slow") ? "Time limit exceeded" : "Wrong answer or an exception",
                    "message", sample ? msg : ""));
        }
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("compiled", r.compiled());
        v.put("diagnostics", diagnostics(r));
        v.put("stdout", "");
        v.put("stderr", r.compiled() && r.tests().isEmpty() ? cap(r.stderr(), 1500) : "");
        v.put("timedOut", r.timedOut());
        v.put("passed", r.passed());
        v.put("total", r.total());
        v.put("allPassed", r.allPassed());
        v.put("failures", failed);
        v.put("failed", failed.stream().map(f -> f.get("name")).toList());
        v.put("summary", !r.compiled() ? "Did not compile" : r.timedOut() ? "Timed out" : r.allPassed() ? "all " + r.total() + " tests passed"
                : r.passed() + " of " + r.total() + " tests passed");
        return v;
    }

    /** The candidate's own compile errors; an error inside the hidden test file is reported without its location, which they cannot open. */
    private static List<Map<String, Object>> diagnostics(RunResult r) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (var d : r.diagnostics()) {
            boolean ours = d.file() != null && d.file().equals("Solution.java") || d.file() != null && d.file().matches("(ListNode|TreeNode)\\.java");
            out.add(Map.of("file", ours ? d.file() : "", "line", ours ? d.line() : 0, "severity", d.severity() == null ? "error" : d.severity(),
                    "message", ours ? d.message() : "Your code doesn't match the method signature in the problem."));
            if (out.size() >= 8) break;
        }
        return out;
    }

    private static String cap(String s, int max) { return s == null ? "" : s.length() > max ? s.substring(0, max) + "…" : s; }

    private void snapshot(InterviewQuestion q, String trigger, Map<String, String> files, String summary) {
        String json = Json.write(files);
        var last = snapshots.findFirstByQuestionIdOrderByIdDesc(q.id);
        if (last.isPresent() && last.get().filesJson.equals(json) && trigger.equals("message")) return;   // unchanged since the last one
        InterviewSnapshot sn = new InterviewSnapshot();
        sn.questionId = q.id; sn.trigger = trigger; sn.filesJson = json; sn.summary = summary; sn.createdAt = now();
        snapshots.save(sn);
    }

    // ---- conversation ----
    /** The candidate says something (typed, or spoken and transcribed). The interviewer sees the whole conversation and the code as it is now. */
    public InterviewViews.Session message(Long userId, Long id, String text, boolean spoken, Map<String, String> files) {
        owned(userId, id);
        String said = text == null ? "" : text.strip();
        if (said.isEmpty()) throw fail(HttpStatus.BAD_REQUEST, "Say or type something first.");
        if (said.length() > MAX_MESSAGE_CHARS) said = said.substring(0, MAX_MESSAGE_CHARS);
        InterviewSession s; InterviewQuestion q; InterviewProblem p; Map<String, String> code; List<InterviewMessage> transcript; long left; int count;
        List<InterviewerPrompts.Overview> overview; List<InterviewNote> pad;
        synchronized (lock(id)) {
            s = sessions.findById(id).orElseThrow(); requireActive(s);
            q = currentQuestion(s); p = problem(q); code = sanitize(p, files);
            pad = notes.findByQuestionIdOrderById(q.id);
            q.filesJson = Json.write(code); questions.save(q);
            transcript = messages.findBySessionIdOrderById(id);
            snapshot(q, "message", code, "Code when the candidate spoke");
            say(s, q, InterviewMessage.CANDIDATE, "chat", said, spoken);
            left = secondsLeft(s); count = planOf(s).size();
            overview = overview(s, q);
        }
        InterviewerService.Reply reply = interviewer.reply(s, p, q, transcript, said, spoken, code, left, count, overview, pad);   // the model call is outside the lock
        synchronized (lock(id)) {
            InterviewSession fresh = sessions.findById(id).orElseThrow();
            fresh.aiCalls = Math.max(fresh.aiCalls, s.aiCalls);
            sessions.save(fresh);
            InterviewQuestion fq = questions.findById(q.id).orElseThrow();
            if (reply.hint()) { fq.hintsUsed++; questions.save(fq); }
            say(fresh, fq, InterviewMessage.INTERVIEWER, reply.hint() ? "hint" : "chat", reply.text(), false);
            applyPadActions(fq, reply.notes());
            return render(fresh);
        }
    }

    /** Every problem of this interview with its state, so the interviewer knows what each is and which one the candidate is on. */
    private List<InterviewerPrompts.Overview> overview(InterviewSession s, InterviewQuestion current) {
        List<InterviewQuestion> qs = questions.findBySessionIdOrderByIdx(s.id);
        Map<Long, InterviewProblem> byId = problems.findAllById(qs.stream().map(x -> x.problemId).toList()).stream().collect(Collectors.toMap(x -> x.id, x -> x));
        return qs.stream().map(x -> {
            InterviewProblem pr = byId.get(x.problemId);
            return new InterviewerPrompts.Overview(x.id, x.idx + 1, pr.title, label(x.topic), x.id.equals(current.id), x.solved, x.testsPassed, x.testsTotal, x.hintsUsed,
                    pr.statementMd.length() > 420 ? pr.statementMd.substring(0, 420) + "…" : pr.statementMd);
        }).toList();
    }

    // ---- the shared notes pad (the candidate and the interviewer both write on it; each edits only what it wrote) ----
    private List<InterviewViews.Note> noteViews(Long questionId) {
        return notes.findByQuestionIdOrderById(questionId).stream()
                .map(n -> new InterviewViews.Note(n.id, n.parentId, n.author, n.kind, n.text, n.status, n.updatedAt.toEpochMilli())).toList();
    }

    /** Adds a block (a note or a dry run) or, with {@code parentId}, a reply in a block's thread, for the problem the candidate is on. Returns that problem's whole pad. */
    public List<InterviewViews.Note> addNote(Long userId, Long id, String text, String kind, Long parentId) {
        owned(userId, id);
        String t = text == null ? "" : text.stripTrailing();
        if (t.length() > (parentId == null ? MAX_BLOCK_CHARS : MAX_REPLY_CHARS)) throw fail(HttpStatus.BAD_REQUEST, "That note is too long.");
        if (parentId != null && t.isBlank()) throw fail(HttpStatus.BAD_REQUEST, "Write something first.");
        synchronized (lock(id)) {
            InterviewSession s = sessions.findById(id).orElseThrow(); requireActive(s);
            InterviewQuestion q = currentQuestion(s);
            InterviewNote n = new InterviewNote();
            n.sessionId = id; n.questionId = q.id; n.author = InterviewNote.YOU; n.text = t;
            if (parentId == null) {
                if (notes.countByQuestionIdAndParentIdIsNull(q.id) >= MAX_NOTE_BLOCKS) throw fail(HttpStatus.BAD_REQUEST, "This problem's notes are full. Delete one first.");
                n.kind = InterviewNote.DRYRUN.equals(kind) ? InterviewNote.DRYRUN : InterviewNote.NOTE;
            } else {
                InterviewNote parent = notes.findById(parentId).filter(x -> q.id.equals(x.questionId) && x.parentId == null).orElseThrow(() -> fail(HttpStatus.NOT_FOUND, "Note not found."));
                if (notes.countByQuestionIdAndParentIdIsNotNull(q.id) >= MAX_NOTE_REPLIES) throw fail(HttpStatus.BAD_REQUEST, "This problem's notes are full.");
                n.parentId = parentId; n.kind = InterviewNote.REPLY;
                if (InterviewNote.DRYRUN.equals(parent.kind) && InterviewNote.SAM.equals(parent.author)) { parent.status = InterviewNote.ANSWERED; parent.updatedAt = now(); notes.save(parent); }   // the interviewer's dry run now has an answer to check
            }
            n.createdAt = now(); n.updatedAt = n.createdAt;
            notes.save(n);
            return noteViews(q.id);
        }
    }

    /** Changes the text of the candidate's own note or reply. */
    public List<InterviewViews.Note> editNote(Long userId, Long id, Long noteId, String text) {
        owned(userId, id);
        String t = text == null ? "" : text.stripTrailing();
        synchronized (lock(id)) {
            InterviewSession s = sessions.findById(id).orElseThrow(); requireActive(s);
            InterviewQuestion q = currentQuestion(s);
            InterviewNote n = notes.findById(noteId).filter(x -> q.id.equals(x.questionId) && InterviewNote.YOU.equals(x.author)).orElseThrow(() -> fail(HttpStatus.NOT_FOUND, "Note not found."));
            if (t.length() > (n.parentId == null ? MAX_BLOCK_CHARS : MAX_REPLY_CHARS)) throw fail(HttpStatus.BAD_REQUEST, "That note is too long.");
            n.text = t; n.updatedAt = now();
            notes.save(n);
            return noteViews(q.id);
        }
    }

    /** Deletes the candidate's own note (and the replies under it) or reply. */
    public List<InterviewViews.Note> deleteNote(Long userId, Long id, Long noteId) {
        owned(userId, id);
        synchronized (lock(id)) {
            InterviewSession s = sessions.findById(id).orElseThrow(); requireActive(s);
            InterviewQuestion q = currentQuestion(s);
            InterviewNote n = notes.findById(noteId).filter(x -> q.id.equals(x.questionId) && InterviewNote.YOU.equals(x.author)).orElseThrow(() -> fail(HttpStatus.NOT_FOUND, "Note not found."));
            if (n.parentId == null) notes.deleteByParentId(n.id);
            notes.delete(n);
            return noteViews(q.id);
        }
    }

    /**
     * Does what the interviewer asked for on the pad. It can add a block of its own, reply in any block's thread (this is how it corrects the candidate's
     * note, or checks a dry run and marks it checked or for another look), and rewrite its own blocks. Nothing else: the candidate's text is never changed.
     */
    private void applyPadActions(InterviewQuestion q, List<InterviewerService.NoteAction> actions) {
        if (actions == null || actions.isEmpty()) return;
        List<InterviewNote> pad = new ArrayList<>(notes.findByQuestionIdOrderById(q.id));
        for (InterviewerService.NoteAction a : actions) {
            String text = a.text().length() > (a.op().equals("reply") ? MAX_REPLY_CHARS : MAX_BLOCK_CHARS) ? a.text().substring(0, a.op().equals("reply") ? MAX_REPLY_CHARS : MAX_BLOCK_CHARS) : a.text();
            InterviewNote target = a.block() == null ? null : pad.stream().filter(x -> x.id.equals(a.block()) && x.parentId == null).findFirst().orElse(null);
            if (a.op().equals("add")) {
                if (pad.stream().filter(x -> x.parentId == null).count() >= MAX_NOTE_BLOCKS) continue;
                InterviewNote n = new InterviewNote();
                n.sessionId = q.sessionId; n.questionId = q.id; n.author = InterviewNote.SAM; n.text = text;
                n.kind = InterviewNote.DRYRUN.equals(a.kind()) ? InterviewNote.DRYRUN : InterviewNote.NOTE;
                n.status = InterviewNote.DRYRUN.equals(n.kind) ? InterviewNote.TODO : null;
                n.createdAt = now(); n.updatedAt = n.createdAt;
                pad.add(notes.save(n));
            } else if (target == null) {
                continue;                                                   // a block that does not exist on this problem
            } else if (a.op().equals("reply")) {
                if (pad.stream().filter(x -> x.parentId != null).count() >= MAX_NOTE_REPLIES) continue;
                InterviewNote n = new InterviewNote();
                n.sessionId = q.sessionId; n.questionId = q.id; n.parentId = target.id; n.author = InterviewNote.SAM; n.kind = InterviewNote.REPLY; n.text = text;
                n.createdAt = now(); n.updatedAt = n.createdAt;
                pad.add(notes.save(n));
                if (a.status() != null && InterviewNote.DRYRUN.equals(target.kind)) { target.status = a.status(); target.updatedAt = now(); notes.save(target); }
            } else if (a.op().equals("revise") && InterviewNote.SAM.equals(target.author)) {
                target.text = text; target.updatedAt = now(); notes.save(target);
            }
        }
    }

    // ---- rendering ----
    private InterviewViews.Session render(InterviewSession s) {
        List<InterviewQuestion> qs = questions.findBySessionIdOrderByIdx(s.id);
        Map<Long, InterviewProblem> byId = problems.findAllById(qs.stream().map(q -> q.problemId).toList()).stream().collect(Collectors.toMap(p -> p.id, p -> p));
        List<InterviewViews.Question> qviews = new ArrayList<>();
        for (InterviewQuestion q : qs) {
            InterviewProblem p = byId.get(q.problemId);
            qviews.add(new InterviewViews.Question(q.idx, p.title, label(q.topic), q.difficulty, q.solved, q.hintsUsed, q.runs, q.submits, q.testsPassed, q.testsTotal, Json.any(q.scoreJson)));
        }
        InterviewViews.Current current = null;
        if (s.status.equals(InterviewSession.ACTIVE) && !qs.isEmpty()) {
            InterviewQuestion q = qs.stream().filter(x -> x.idx == s.currentIndex).findFirst().orElse(qs.get(qs.size() - 1));
            InterviewProblem p = byId.get(q.problemId);
            current = new InterviewViews.Current(q.idx, problemView(p), Json.files(q.filesJson), Json.any(q.lastRunJson), q.hintsUsed, q.runs, q.submits, q.solved, q.testsPassed, q.testsTotal, noteViews(q.id));
        }
        List<InterviewViews.Message> msgs = messages.findBySessionIdOrderById(s.id).stream()
                .map(m -> new InterviewViews.Message(m.id, m.role, m.kind, m.content, m.spoken, m.createdAt.toEpochMilli())).toList();
        return new InterviewViews.Session(s.id, s.status, s.mode, s.topic, s.topic == null ? "Mixed topics" : label(s.topic), s.durationMin, planOf(s).size(), now().toEpochMilli(),
                s.deadlineAt == null ? null : s.deadlineAt.toEpochMilli(), s.endedAt == null ? null : s.endedAt.toEpochMilli(), s.endReason, current, qviews, msgs,
                interviewer.available(), Json.any(s.reportJson), s.overallScore);
    }

    static InterviewViews.Problem problemView(InterviewProblem p) {
        return new InterviewViews.Problem(p.title, p.topic, label(p.topic), p.difficulty, p.expectedMinutes, p.statementMd, Json.any(p.examplesJson),
                Json.files(p.starterFilesJson), p.sampleCount, p.hiddenCount);
    }

    static String label(String topicId) { return Topic.find(topicId).map(t -> t.label).orElse(topicId); }
}
