package com.codeway.interview;

import com.codeway.service.Json;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * Builds the final report once an interview has ended: per-question rubric scores (exact arithmetic in {@link ScoreCalculator}, the conversation
 * dimensions judged by the model), the overall score and verdict, and the learner's topic scores. It runs in the background, is safe to ask for
 * twice, and always ends with a report: if the model is unavailable the judged dimensions are estimated and the report says so.
 */
@Service
public class InterviewReportService {
    private static final int MAX_TRANSCRIPT_LINES = 80;

    private final InterviewSessionRepo sessions;
    private final InterviewQuestionRepo questions;
    private final InterviewMessageRepo messages;
    private final InterviewProblemRepo problems;
    private final TopicScoreRepo topicScores;
    private final InterviewJudge judge;
    private final InterviewNoteRepo notes;
    private final ExecutorService pool = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(50),
            r -> { Thread t = new Thread(r, "interview-reports"); t.setDaemon(true); return t; });
    private final Set<Long> inflight = ConcurrentHashMap.newKeySet();

    public InterviewReportService(InterviewSessionRepo sessions, InterviewQuestionRepo questions, InterviewMessageRepo messages, InterviewProblemRepo problems,
                                  TopicScoreRepo topicScores, InterviewJudge judge, InterviewNoteRepo notes) {
        this.notes = notes; this.sessions = sessions; this.questions = questions; this.messages = messages; this.problems = problems; this.topicScores = topicScores; this.judge = judge;
    }

    /** Starts the report in the background unless it is already being made. */
    public void schedule(Long sessionId) {
        if (!inflight.add(sessionId)) return;
        try { pool.execute(() -> { try { build(sessionId); } catch (Throwable t) { System.err.println("[interview] report " + sessionId + " failed: " + t); } finally { inflight.remove(sessionId); } }); }
        catch (RejectedExecutionException e) { inflight.remove(sessionId); }
    }

    /** Builds and stores the report; does nothing if there is one. */
    void build(Long sessionId) {
        InterviewSession s = sessions.findById(sessionId).orElse(null);
        if (s == null || s.reportJson != null || !InterviewSession.COMPLETED.equals(s.status)) return;
        List<InterviewQuestion> qs = questions.findBySessionIdOrderByIdx(sessionId);
        Map<Long, InterviewProblem> byId = problems.findAllById(qs.stream().map(q -> q.problemId).toList()).stream().collect(Collectors.toMap(p -> p.id, p -> p));
        List<Map<String, Object>> items = new ArrayList<>();
        List<int[]> scored = new ArrayList<>();
        boolean allFromModel = true;
        StringBuilder digest = new StringBuilder();
        for (InterviewQuestion q : qs) {
            InterviewProblem p = byId.get(q.problemId);
            List<InterviewMessage> msgs = messages.findBySessionIdOrderById(sessionId).stream().filter(m -> Objects.equals(m.questionId, q.id)).toList();
            boolean attempted = q.runs > 0 || q.submits > 0 || msgs.stream().anyMatch(m -> InterviewMessage.CANDIDATE.equals(m.role));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", q.idx); item.put("title", p.title); item.put("topic", q.topic); item.put("topicLabel", InterviewService.label(q.topic));
            item.put("difficulty", q.difficulty); item.put("solved", q.solved); item.put("testsPassed", q.testsPassed); item.put("testsTotal", q.testsTotal);
            item.put("hintsUsed", q.hintsUsed); item.put("runs", q.runs); item.put("submits", q.submits);
            long minutes = q.spent(Instant.now()) / 60;
            item.put("minutes", minutes);
            item.put("attempted", attempted);
            item.put("reference", reference(p));
            if (!attempted) {
                item.put("total", 0); item.put("feedback", "You didn't get to this question.");
                q.scoreJson = Json.write(item); questions.save(q);
                items.add(item);
                continue;
            }
            item.put("pad", padItems(q.id));
            Optional<InterviewJudge.Judgement> j = judge.judgeQuestion(p, transcript(msgs) + padForJudge(q.id), Json.files(q.filesJson).getOrDefault("Solution.java", ""), resultsLine(q), q.hintsUsed, (int) minutes);
            allFromModel &= j.isPresent();
            ScoreCalculator.Judged judged = j.map(InterviewJudge.Judgement::judged).orElseGet(() -> ScoreCalculator.estimate(q.solved, q.testsPassed, q.testsTotal));
            ScoreCalculator.Breakdown b = ScoreCalculator.score(q.solved, q.testsPassed, q.testsTotal, q.hintsUsed, q.solvedAtSecond, p.expectedMinutes, judged);
            item.put("total", b.total());
            item.put("breakdown", breakdown(b));
            item.put("estimated", j.isEmpty());
            item.put("feedback", j.map(InterviewJudge.Judgement::feedback).orElse("The written feedback is unavailable for this question, so the conversation scores are estimates from the result."));
            item.put("strengths", j.map(InterviewJudge.Judgement::strengths).orElse(List.of()));
            item.put("improvements", j.map(InterviewJudge.Judgement::improvements).orElse(List.of()));
            item.put("complexityClaimed", j.map(InterviewJudge.Judgement::complexityClaimed).orElse(""));
            item.put("complexityCorrect", j.map(x -> x.complexityCorrect()).orElse(null));
            q.scoreJson = Json.write(item); questions.save(q);
            items.add(item);
            scored.add(new int[]{b.total(), q.difficulty});
            digest.append("- ").append(p.title).append(" (").append(InterviewService.label(q.topic)).append(", difficulty ").append(q.difficulty).append("): ")
                    .append(b.total()).append("/100, ").append(q.solved ? "solved" : q.testsPassed + " of " + q.testsTotal + " hidden tests").append(", hints ").append(q.hintsUsed)
                    .append(". ").append(item.get("feedback")).append('\n');
            updateTopic(s.userId, q.topic, b.total());
        }
        int overall = ScoreCalculator.overall(scored);
        Optional<InterviewJudge.Narrative> story = scored.isEmpty() ? Optional.empty()
                : judge.narrate(digest.toString(), qs.stream().map(q -> InterviewService.label(q.topic)).distinct().collect(Collectors.joining(", ")));
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("overall", overall);
        report.put("verdict", scored.isEmpty() ? "Not attempted" : ScoreCalculator.verdict(overall));
        report.put("asked", qs.size()); report.put("planned", Json.list(s.planJson).size());
        report.put("endReason", s.endReason);
        report.put("estimated", !allFromModel);
        report.put("questions", items);
        var narrative = story.orElseGet(() -> fallbackNarrative(items));
        report.put("summary", narrative.summary()); report.put("strengths", narrative.strengths());
        report.put("weaknesses", narrative.weaknesses()); report.put("practice", narrative.practice());
        s.overallScore = (double) overall;
        s.verdict = (String) report.get("verdict");
        s.reportJson = Json.write(report);
        sessions.save(s);
    }

    private void updateTopic(Long userId, String topic, int score) {
        TopicScore t = topicScores.findByUserIdAndTopic(userId, topic).orElseGet(() -> { TopicScore n = new TopicScore(); n.userId = userId; n.topic = topic; return n; });
        t.score = ScoreCalculator.blend(t.score, t.samples, score);
        t.samples++; t.updatedAt = Instant.now();
        topicScores.save(t);
    }

    static Map<String, Object> breakdown(ScoreCalculator.Breakdown b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("correctness", Map.of("score", b.correctness(), "max", ScoreCalculator.CORRECTNESS));
        m.put("approach", Map.of("score", b.approach(), "max", ScoreCalculator.APPROACH));
        m.put("complexity", Map.of("score", b.complexity(), "max", ScoreCalculator.COMPLEXITY));
        m.put("quality", Map.of("score", b.quality(), "max", ScoreCalculator.QUALITY));
        m.put("understanding", Map.of("score", b.understanding(), "max", ScoreCalculator.UNDERSTANDING));
        m.put("communication", Map.of("score", b.communication(), "max", ScoreCalculator.COMMUNICATION));
        m.put("hints", b.hints()); m.put("time", b.time());
        return m;
    }

    /** What the candidate is shown afterwards: the answer key and the interviewer's notes, so the interview teaches as well as scores. */
    private static Map<String, Object> reference(InterviewProblem p) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("solution", Json.files(p.referenceJson).getOrDefault("Solution.java", ""));
        Object notes = Json.any(p.notesJson);
        r.put("notes", notes);
        return r;
    }

    private List<Map<String, Object>> padItems(Long questionId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (InterviewNote n : notes.findByQuestionIdOrderById(questionId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", n.id); m.put("parentId", n.parentId); m.put("author", n.author); m.put("kind", n.kind); m.put("text", n.text); m.put("status", n.status);
            out.add(m);
        }
        return out;
    }

    /** What the candidate worked out on the notes pad (their notes and dry runs, and the interviewer's checks), so the judge sees reasoning that was never said aloud. */
    private String padForJudge(Long questionId) {
        List<InterviewNote> pad = notes.findByQuestionIdOrderById(questionId);
        return pad.isEmpty() ? "" : "\n[NOTES PAD, written during the question]\n" + InterviewerPrompts.notesPad(pad);
    }

    static String transcript(List<InterviewMessage> msgs) {
        List<InterviewMessage> tail = msgs.size() > MAX_TRANSCRIPT_LINES ? msgs.subList(msgs.size() - MAX_TRANSCRIPT_LINES, msgs.size()) : msgs;
        StringBuilder sb = new StringBuilder();
        for (InterviewMessage m : tail) {
            String text = m.content.length() > 500 ? m.content.substring(0, 500) + "…" : m.content;
            sb.append(switch (m.role) { case InterviewMessage.CANDIDATE -> "C: "; case InterviewMessage.INTERVIEWER -> "S: "; default -> "[" ; }).append(text)
                    .append(InterviewMessage.EVENT.equals(m.role) ? "]" : "").append('\n');
        }
        return sb.length() == 0 ? "(nothing was said)" : sb.toString();
    }

    private static String resultsLine(InterviewQuestion q) {
        return (q.solved ? "Solved: every hidden test passed" : "Not solved") + "; best hidden-test result " + q.testsPassed + " of " + q.testsTotal + "; "
                + q.runs + " runs and " + q.submits + " submits.";
    }

    /** Used when the model cannot write the summary: built from the scores alone. */
    static InterviewJudge.Narrative fallbackNarrative(List<Map<String, Object>> items) {
        var attempted = items.stream().filter(i -> Boolean.TRUE.equals(i.get("attempted"))).toList();
        if (attempted.isEmpty()) return new InterviewJudge.Narrative("No question was attempted, so there is nothing to assess.", List.of(), List.of(), List.of("Start with a 30 minute interview on a topic you know."));
        var solved = attempted.stream().filter(i -> Boolean.TRUE.equals(i.get("solved"))).count();
        List<String> strengths = new ArrayList<>(), weaknesses = new ArrayList<>(), practice = new ArrayList<>();
        for (var i : attempted) {
            String label = String.valueOf(i.get("topicLabel"));
            if (Boolean.TRUE.equals(i.get("solved"))) strengths.add("Solved \"" + i.get("title") + "\" (" + label + ").");
            else { weaknesses.add("Did not get \"" + i.get("title") + "\" passing every test."); practice.add("More " + label + " problems."); }
        }
        return new InterviewJudge.Narrative("You solved " + solved + " of " + attempted.size() + " attempted questions. A written summary was not available this time.", strengths, weaknesses, practice);
    }
}
