package com.codeway.interview;

import com.codeway.ai.AiClient;
import com.codeway.ai.InterviewQuota;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InterviewerServiceTest {
    @Test void aJsonReplyIsReadAndAHintIsCountedOnlyWhileHintsRemain() {
        String raw = "{\"reply\":\"Think about what you keep as you scan.\",\"hint\":true,\"stage\":\"approach\"}";
        assertTrue(InterviewerService.parse(raw, true).hint());
        assertFalse(InterviewerService.parse(raw, false).hint(), "past the hint limit nothing more is counted");
        assertEquals("approach", InterviewerService.parse(raw, true).stage());
    }

    @Test void aReplyThatIsNotJsonIsStillSpokenAsIs() {
        var r = InterviewerService.parse("Sure, go ahead.", true);
        assertEquals("Sure, go ahead.", r.text());
        assertFalse(r.hint());
    }

    @Test void theInterviewerSeesTheCodeWithLineNumbersAndTheLatestResults() {
        String turn = InterviewerPrompts.turn("1 of 2 - Tallest tower", "Does this work?", false, 1500, 300, Map.of("Solution.java", "class Solution {\n  int f() { return 0; }\n}"),
                "1 of 2 passed, failing: [Example 2]", null, 1);
        assertTrue(turn.contains("2:   int f() { return 0; }"));
        assertTrue(turn.contains("Time left in the interview: 25 min"));
        assertTrue(turn.contains("Hints given: 1 of 3"));
        assertTrue(turn.contains("1 of 2 passed, failing: [Example 2]"));
        assertTrue(turn.contains("not submitted yet"));
    }

    @Test void theSystemPromptCarriesTheNotesAndTheRulesThatKeepTheSolutionSecret() {
        InterviewProblem p = InterviewProblemServiceTest.problem();
        String sys = InterviewerPrompts.system(p, 45, 1, 2, 0, List.of());
        assertTrue(sys.contains("one pass"), "the private notes reach the model");
        assertTrue(sys.contains("Never give the solution"));
        assertTrue(sys.contains("never reveal them"));
    }

    @Test void theInterviewUsesItsOwnAllowanceNotTheSharedOne() {
        AiClient ai = mock(AiClient.class);
        when(ai.isConfigured()).thenReturn(true);
        when(ai.hintModel()).thenReturn("m");
        InterviewQuota quota = new InterviewQuota(80, 600);
        when(ai.converse(eq(quota), anyString(), anyString(), anyList(), anyBoolean())).thenReturn("{\"reply\":\"ok\",\"hint\":false,\"stage\":\"coding\"}");
        var service = new InterviewerService(ai, quota);
        InterviewSession s = new InterviewSession(); s.durationMin = 30;
        InterviewQuestion q = new InterviewQuestion(); q.idx = 0; q.id = 1L; q.startedAt = java.time.Instant.now();
        var reply = service.reply(s, InterviewProblemServiceTest.problem(), q, List.of(), "hello", false, Map.of("Solution.java", "x"), 1200, 1, List.of());
        assertEquals("ok", reply.text());
        assertEquals(1, s.aiCalls);
        verify(ai).converse(same(quota), anyString(), anyString(), anyList(), eq(true));
    }

    @Test void whenTheInterviewIsOutOfAiCallsItSaysSoInsteadOfFailing() {
        AiClient ai = mock(AiClient.class);
        when(ai.isConfigured()).thenReturn(true);
        var service = new InterviewerService(ai, new InterviewQuota(80, 600));
        InterviewSession s = new InterviewSession(); s.aiCalls = InterviewerService.MAX_AI_CALLS_PER_INTERVIEW;
        var reply = service.reply(s, InterviewProblemServiceTest.problem(), new InterviewQuestion(), List.of(), "hi", false, Map.of(), 100, 1, List.of());
        assertFalse(reply.fromModel());
        verify(ai, never()).converse(any(), anyString(), anyString(), anyList(), anyBoolean());
    }

    @Test void aDailyLimitReplyDoesNotCrashTheInterview() {
        AiClient ai = mock(AiClient.class);
        when(ai.isConfigured()).thenReturn(true);
        when(ai.hintModel()).thenReturn("m");
        when(ai.converse(any(), anyString(), anyString(), anyList(), anyBoolean())).thenThrow(new AiClient.QuotaExceeded("limit"));
        InterviewSession s = new InterviewSession(); s.durationMin = 30;
        InterviewQuestion q = new InterviewQuestion(); q.startedAt = java.time.Instant.now();
        var reply = new InterviewerService(ai, new InterviewQuota(1, 1)).reply(s, InterviewProblemServiceTest.problem(), q, List.of(), "hi", false, Map.of("Solution.java", ""), 100, 1, List.of());
        assertFalse(reply.fromModel());
        assertFalse(reply.hint());
    }

    private static InterviewerPrompts.Overview ov(long id, int n, String title, boolean current) {
        return new InterviewerPrompts.Overview(id, n, title, "Arrays & Hashing", current, false, 0, 0, 0, "Summary of " + title);
    }

    @Test void theSystemPromptListsEveryProblemMarksTheCurrentOneAndSaysHowToHandleAmbiguity() {
        String sys = InterviewerPrompts.system(InterviewProblemServiceTest.problem(), 60, 2, 3, 0, List.of(ov(1, 1, "Tallest tower", false), ov(2, 2, "Frequent flyers", true), ov(3, 3, "Third", false)));
        assertTrue(sys.contains("1. Tallest tower"));
        assertTrue(sys.contains("2. Frequent flyers (Arrays & Hashing) - no submission yet, hints used 0   <== THE CANDIDATE IS ON THIS ONE NOW"));
        assertTrue(sys.contains("3 PROBLEMS"));
        assertTrue(sys.contains("ask which problem they mean"));
        assertTrue(sys.contains("PRIVATE NOTES FOR THE CURRENT PROBLEM ONLY"));
    }

    @Test void theLatestTurnNamesTheCurrentProblem() {
        String turn = InterviewerPrompts.turn("2 of 3 - Frequent flyers", "Is it sorted?", false, 1500, 60, Map.of("Solution.java", "x"), null, null, 0);
        assertTrue(turn.startsWith("[CURRENT PROBLEM: 2 of 3 - Frequent flyers]"));
    }

    @Test void linesFromAnotherProblemAreTaggedAndRunNotesFromItAreLeftOut() {
        AiClient ai = mock(AiClient.class);
        when(ai.isConfigured()).thenReturn(true);
        when(ai.hintModel()).thenReturn("m");
        var sent = org.mockito.ArgumentCaptor.forClass(List.class);
        when(ai.converse(any(), anyString(), anyString(), sent.capture(), anyBoolean())).thenReturn("{\"reply\":\"ok\",\"hint\":false,\"stage\":\"coding\"}");
        InterviewSession s = new InterviewSession(); s.durationMin = 45;
        InterviewQuestion q = new InterviewQuestion(); q.idx = 1; q.id = 2L; q.startedAt = java.time.Instant.now();
        InterviewMessage onFirst = msg(1L, InterviewMessage.CANDIDATE, "chat", "I think a hash map works here");
        InterviewMessage firstRun = msg(1L, InterviewMessage.EVENT, "run", "Run: 1 of 2 sample tests passed");
        InterviewMessage switched = msg(2L, InterviewMessage.EVENT, "switch", "The candidate switched to problem 2 of 3: Frequent flyers");
        InterviewMessage onSecond = msg(2L, InterviewMessage.CANDIDATE, "chat", "Is the input sorted?");
        new InterviewerService(ai, new InterviewQuota(1, 1)).reply(s, InterviewProblemServiceTest.problem(), q, List.of(onFirst, firstRun, switched, onSecond), "And duplicates?", false,
                Map.of("Solution.java", "x"), 900, 3, List.of(ov(1, 1, "Tallest tower", false), ov(2, 2, "Frequent flyers", true)));
        @SuppressWarnings("unchecked") List<AiClient.Msg> history = sent.getValue();
        String all = history.stream().map(AiClient.Msg::content).reduce("", (a, b) -> a + "\n" + b);
        assertTrue(all.contains("(Problem 1: Tallest tower) I think a hash map works here"), "a line about another problem says which");
        assertFalse(all.contains("1 of 2 sample tests"), "another problem's run result is not mixed into this conversation");
        assertTrue(all.contains("[note] The candidate switched to problem 2 of 3: Frequent flyers"), "the switch itself is shown");
        assertTrue(all.contains("Is the input sorted?"));
        assertFalse(all.contains("(Problem 2: Frequent flyers) Is the input sorted?"), "the current problem's lines are not tagged");
    }

    private static InterviewMessage msg(long questionId, String role, String kind, String text) {
        InterviewMessage m = new InterviewMessage();
        m.questionId = questionId; m.role = role; m.kind = kind; m.content = text;
        return m;
    }
}
