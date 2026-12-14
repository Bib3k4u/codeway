package com.codeway.interview;

import com.codeway.service.Json;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DataJpaTest
class InterviewReportServiceTest {
    @Autowired InterviewSessionRepo sessions;
    @Autowired InterviewQuestionRepo questions;
    @Autowired InterviewMessageRepo messages;
    @Autowired InterviewProblemRepo problems;
    @Autowired InterviewNoteRepo notes;
    @Autowired TopicScoreRepo topicScores;

    InterviewJudge judge;
    InterviewReportService service;
    InterviewSession session;
    InterviewQuestion question;

    @BeforeEach void setUp() {
        judge = mock(InterviewJudge.class);
        service = new InterviewReportService(sessions, questions, messages, problems, topicScores, judge, notes);
        InterviewProblem p = InterviewProblemServiceTest.problem();
        p.topic = "two-pointers"; p.validated = true; p.contentVersion = 1; p.expectedMinutes = 20;
        p = problems.save(p);
        session = new InterviewSession();
        session.userId = 5L; session.mode = "topic"; session.topic = "two-pointers"; session.durationMin = 30; session.status = InterviewSession.COMPLETED;
        session.endReason = "finished"; session.planJson = Json.write(List.of(Map.of("topic", "two-pointers", "difficulty", 2)));
        session = sessions.save(session);
        question = new InterviewQuestion();
        question.sessionId = session.id; question.userId = 5L; question.idx = 0; question.problemId = p.id; question.topic = "two-pointers"; question.difficulty = 2;
        question.startedAt = Instant.now().minusSeconds(600); question.finishedAt = Instant.now();
        question.filesJson = Json.write(Map.of("Solution.java", "class Solution {}"));
        question.solved = true; question.testsPassed = 9; question.testsTotal = 9; question.solvedAtSecond = 500; question.runs = 2; question.submits = 1; question.hintsUsed = 1;
        question = questions.save(question);
        InterviewMessage m = new InterviewMessage();
        m.sessionId = session.id; m.questionId = question.id; m.role = InterviewMessage.CANDIDATE; m.kind = "chat"; m.content = "I would use two pointers, O(n).";
        messages.save(m);
    }

    private InterviewJudge.Judgement judged() {
        return new InterviewJudge.Judgement(new ScoreCalculator.Judged(20, 12, 8, 7, 8), "Clear approach.", List.of("Two pointers"), List.of("State edge cases"), "O(n)", true, true);
    }

    @Test void theReportCombinesComputedAndJudgedScoresAndStoresThem() {
        when(judge.judgeQuestion(any(), anyString(), anyString(), anyString(), anyInt(), anyInt())).thenReturn(Optional.of(judged()));
        when(judge.narrate(anyString(), anyString())).thenReturn(Optional.of(new InterviewJudge.Narrative("Solid.", List.of("a"), List.of("b"), List.of("c"))));
        service.build(session.id);
        InterviewSession done = sessions.findById(session.id).orElseThrow();
        var report = Json.M.valueToTree(Json.any(done.reportJson));
        // 30 correctness + 20 + 12 + 8 + 7 + 8 = 85, minus one hint (3) = 82
        assertEquals(82, report.path("overall").asInt());
        assertEquals(82.0, done.overallScore);
        assertEquals("Hire", report.path("verdict").asText());
        assertFalse(report.path("estimated").asBoolean());
        assertEquals("Solid.", report.path("summary").asText());
        var q = report.path("questions").get(0);
        assertEquals(-3.0, q.path("breakdown").path("hints").asDouble());
        assertTrue(q.path("reference").path("solution").asText().contains("class Solution"), "the answer key is shown afterwards");
        assertEquals("O(n)", q.path("complexityClaimed").asText());
    }

    @Test void whenTheModelIsUnavailableTheReportIsStillWrittenAndSaysItIsEstimated() {
        when(judge.judgeQuestion(any(), anyString(), anyString(), anyString(), anyInt(), anyInt())).thenReturn(Optional.empty());
        when(judge.narrate(anyString(), anyString())).thenReturn(Optional.empty());
        service.build(session.id);
        var report = Json.M.valueToTree(Json.any(sessions.findById(session.id).orElseThrow().reportJson));
        assertTrue(report.path("estimated").asBoolean());
        assertTrue(report.path("questions").get(0).path("estimated").asBoolean());
        assertTrue(report.path("overall").asInt() > 0);
        assertTrue(report.path("strengths").size() > 0, "a summary is built from the scores");
    }

    @Test void aQuestionNeverTouchedScoresZeroAndIsNotJudged() {
        messages.deleteAll();
        question.runs = 0; question.submits = 0; question.solved = false; question.testsPassed = 0; question.testsTotal = 0;
        questions.save(question);
        service.build(session.id);
        var report = Json.M.valueToTree(Json.any(sessions.findById(session.id).orElseThrow().reportJson));
        assertEquals(0, report.path("overall").asInt());
        assertEquals("Not attempted", report.path("verdict").asText());
        verifyNoInteractions(judge);
        assertTrue(topicScores.findAll().isEmpty(), "a question that was not attempted says nothing about the topic");
    }

    @Test void topicScoresAreUpdatedOnceAndTheReportIsNotBuiltTwice() {
        when(judge.judgeQuestion(any(), anyString(), anyString(), anyString(), anyInt(), anyInt())).thenReturn(Optional.of(judged()));
        when(judge.narrate(anyString(), anyString())).thenReturn(Optional.empty());
        service.build(session.id);
        service.build(session.id);
        var t = topicScores.findByUserIdAndTopic(5L, "two-pointers").orElseThrow();
        assertEquals(1, t.samples, "building twice must not count the same interview twice");
        assertEquals(82.0, t.score);
        verify(judge, times(1)).judgeQuestion(any(), anyString(), anyString(), anyString(), anyInt(), anyInt());
    }

    @Test void progressNamesTheWeakestPractisedTopicAndListsHistory() {
        topicScores.save(score("trees", 40, 3));
        topicScores.save(score("stack", 75, 2));
        topicScores.save(score("graphs", 40, 1));
        var progress = new InterviewProgressService(sessions, topicScores).progress(5L);
        assertEquals("graphs", progress.weakest().id(), "equal scores: the topic with less evidence first");
        assertEquals("low", progress.weakest().confidence());
        assertEquals(Topic.values().length, progress.topics().size());
        assertNull(progress.topics().stream().filter(t -> t.id().equals("heap")).findFirst().orElseThrow().score(), "topics never practised have no score");
        assertNull(new InterviewProgressService(sessions, topicScores).progress(99L).weakest());
    }

    private InterviewSession finished(Long user, String topic, String verdict, double overall, int ageDays) {
        InterviewSession x = new InterviewSession();
        x.userId = user; x.mode = topic == null ? "mixed" : "topic"; x.topic = topic; x.durationMin = 30; x.status = InterviewSession.COMPLETED;
        x.planJson = Json.write(List.of(Map.of("topic", "trees", "difficulty", 2))); x.verdict = verdict; x.overallScore = overall;
        x.createdAt = Instant.now().minusSeconds(ageDays * 86400L + 60);
        return sessions.save(x);
    }

    @Test void historyIsPagedNewestFirstAndOnlyTheLearnersOwn() {
        sessions.deleteAll();
        for (int i = 0; i < 30; i++) finished(5L, "trees", "Hire", 70 + i % 5, i);
        finished(99L, "trees", "Hire", 90, 0);                               // someone else's
        var progress = new InterviewProgressService(sessions, topicScores);
        var first = progress.history(5L, 0, 12, null, null, null, 0);
        assertEquals(12, first.items().size());
        assertEquals(30, first.total());
        assertEquals(3, first.pages());
        assertTrue(first.items().get(0).at() > first.items().get(11).at(), "newest first");
        assertEquals(6, progress.history(5L, 2, 12, null, null, null, 0).items().size(), "the last page holds the rest");
        assertEquals(30, progress.history(5L, 0, 500, null, null, null, 0).items().size(), "a huge page size is capped, and 30 is all there is");
    }

    @Test void historyCanBeFilteredByTopicVerdictAndAge() {
        sessions.deleteAll();
        finished(5L, "trees", "Hire", 80, 1);
        finished(5L, "graphs", "Borderline", 58, 2);
        finished(5L, null, "Hire", 77, 40);
        var progress = new InterviewProgressService(sessions, topicScores);
        assertEquals(1, progress.history(5L, 0, 12, null, "trees", null, 0).total());
        assertEquals(1, progress.history(5L, 0, 12, null, "mixed", null, 0).total(), "mixed interviews have no single topic");
        assertEquals(2, progress.history(5L, 0, 12, null, null, "Hire", 0).total());
        assertEquals(2, progress.history(5L, 0, 12, null, null, null, 7).total(), "only the last week");
    }

    @Test void historySearchMatchesTheTopicNameAndTheVerdictCaseInsensitively() {
        sessions.deleteAll();
        finished(5L, "sliding-window", "Strong hire", 91, 1);
        finished(5L, "trees", "Lean no hire", 45, 2);
        finished(5L, null, "Hire", 75, 3);
        var progress = new InterviewProgressService(sessions, topicScores);
        assertEquals(1, progress.history(5L, 0, 12, "SLIDING", null, null, 0).total());
        assertEquals("Sliding window", progress.history(5L, 0, 12, "sliding", null, null, 0).items().get(0).topicLabel());
        assertEquals(3, progress.history(5L, 0, 12, "hire", null, null, 0).total(), "the verdict text is searched: Strong hire, Lean no hire and Hire all match");
        assertEquals(1, progress.history(5L, 0, 12, "no hire", null, null, 0).total());
        assertEquals(1, progress.history(5L, 0, 12, "mixed", null, null, 0).total());
        assertEquals(0, progress.history(5L, 0, 12, "zzz", null, null, 0).total());
    }

    private TopicScore score(String topic, double score, int samples) {
        TopicScore t = new TopicScore(); t.userId = 5L; t.topic = topic; t.score = score; t.samples = samples;
        return t;
    }

    @Test void theJudgeReadsTheNotesPadAndTheReportKeepsIt() {
        InterviewNote dry = new InterviewNote();
        dry.sessionId = session.id; dry.questionId = question.id; dry.author = InterviewNote.SAM; dry.kind = InterviewNote.DRYRUN; dry.status = InterviewNote.CHECKED;
        dry.text = "Trace [1,2,3] with k=2"; dry.createdAt = Instant.now(); dry.updatedAt = dry.createdAt;
        dry = notes.save(dry);
        InterviewNote mine = new InterviewNote();
        mine.sessionId = session.id; mine.questionId = question.id; mine.parentId = dry.id; mine.author = InterviewNote.YOU; mine.kind = InterviewNote.REPLY;
        mine.text = "left=0 right=1 sum=3"; mine.createdAt = Instant.now(); mine.updatedAt = mine.createdAt;
        notes.save(mine);
        var sent = org.mockito.ArgumentCaptor.forClass(String.class);
        when(judge.judgeQuestion(any(), sent.capture(), anyString(), anyString(), anyInt(), anyInt())).thenReturn(Optional.of(judged()));
        when(judge.narrate(anyString(), anyString())).thenReturn(Optional.empty());
        service.build(session.id);
        assertTrue(sent.getValue().contains("NOTES PAD"));
        assertTrue(sent.getValue().contains("left=0 right=1 sum=3"));
        var report = Json.M.valueToTree(Json.any(sessions.findById(session.id).orElseThrow().reportJson));
        assertEquals(2, report.path("questions").get(0).path("pad").size());
    }
}
