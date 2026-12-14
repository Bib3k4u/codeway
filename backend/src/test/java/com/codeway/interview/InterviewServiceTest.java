package com.codeway.interview;

import com.codeway.runner.LocalRunner;
import com.codeway.service.Json;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The interview lifecycle against a real (in-memory) database: the clock, the allowance, run and submit, the conversation and who may see what. */
@DataJpaTest
class InterviewServiceTest {
    @Autowired InterviewSessionRepo sessions;
    @Autowired InterviewQuestionRepo questions;
    @Autowired InterviewMessageRepo messages;
    @Autowired InterviewSnapshotRepo snapshots;
    @Autowired InterviewNoteRepo notes;
    @Autowired InterviewProblemRepo problems;

    static final Long USER = 7L;
    MutableClock clock;
    InterviewerService interviewer;
    InterviewReportService reports;
    InterviewProblemService bank;
    InterviewService service;
    InterviewProblem stored;

    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-10T10:00:00Z");
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return now; }
        void advance(long seconds) { now = now.plusSeconds(seconds); }
    }

    @BeforeEach void setUp() {
        clock = new MutableClock();
        stored = InterviewProblemServiceTest.problem();
        stored.validated = true; stored.contentVersion = 1; stored.sampleCount = 2; stored.hiddenCount = 9;
        stored.testNamesJson = Json.write(List.of("Example 1", "Example 2", "single element", "all equal values", "maximum at the start", "maximum at the end",
                "negative numbers only", "zero among negatives", "large input is fast"));
        stored = problems.save(stored);
        bank = mock(InterviewProblemService.class);
        when(bank.pick(any(), any(), anyInt(), any(), any(), anyLong())).thenReturn(stored);
        interviewer = mock(InterviewerService.class);
        reports = mock(InterviewReportService.class);
        when(interviewer.available()).thenReturn(true);
        when(interviewer.reply(any(), any(), any(), any(), anyString(), anyBoolean(), any(), anyLong(), anyInt(), any(), any()))
                .thenReturn(new InterviewerService.Reply("What is your approach?", false, "approach", true));
        service = new InterviewService(sessions, questions, messages, snapshots, notes, problems, bank, interviewer, reports, new LocalRunner(), 2, clock);
    }

    private InterviewViews.Session begin(int minutes) {
        InterviewSession s = service.start(USER, "mixed", null, minutes);
        return service.view(USER, s.id);
    }

    private static Map<String, String> solved() { return Map.of("Solution.java", InterviewProblemServiceTest.REFERENCE); }

    @Test void startingBeginsTheClockAndGreetsWithTheFirstProblem() {
        var v = begin(30);
        assertEquals("ACTIVE", v.status());
        assertEquals(1, v.questionCount());
        assertEquals(clock.now.plusSeconds(1800).toEpochMilli(), v.deadlineAt());
        assertEquals("Tallest tower", v.current().problem().title());
        assertEquals(1, v.messages().size());
        assertEquals("interviewer", v.messages().get(0).role());
    }

    @Test void thePresetsGiveTheAgreedNumberOfQuestions() {
        assertEquals(1, begin(30).questionCount());
        service.end(USER, sessions.findAll().get(0).id);
        clock.advance(1);
        assertEquals(2, begin(45).questionCount());
    }

    @Test void theApiNeverCarriesTheSolutionOrHiddenTests() throws Exception {
        String json = Json.write(begin(30));
        assertFalse(json.contains("maxOf(int[] a) { int m"), "the reference solution stays on the server");
        assertFalse(json.contains("maximum at the start"), "hidden test names stay on the server");
        assertFalse(json.contains("one pass"), "the interviewer's private notes stay on the server");
    }

    @Test void aSecondStartReturnsTheInterviewUnderWayInsteadOfUsingTheAllowance() {
        var first = service.start(USER, "mixed", null, 30);
        var second = service.start(USER, "mixed", null, 30);
        assertEquals(first.id, second.id);
        assertEquals(1, sessions.count());
    }

    @Test void twoInterviewsPerDayThenTheLimitAppliesUntilMidnight() {
        for (int i = 0; i < 2; i++) { var v = begin(30); service.end(USER, v.id()); }
        var e = assertThrows(ResponseStatusException.class, () -> service.start(USER, "mixed", null, 30));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, e.getStatusCode());
        assertEquals(2, service.catalog(USER).today().used());
        clock.advance(24 * 3600);
        assertDoesNotThrow(() -> service.start(USER, "mixed", null, 30), "the allowance resets with the UTC day");
    }

    @Test void aCancelledInterviewDoesNotUseTheAllowance() {
        when(bank.pick(any(), any(), anyInt(), any(), any(), anyLong())).thenReturn(null);   // no problem could be made
        var v = begin(30);
        assertEquals("CANCELLED", v.status());
        assertEquals(0, service.catalog(USER).today().used());
    }

    @Test void whenTheProblemIsStillBeingWrittenTheInterviewWaitsWithoutStartingTheClock() {
        when(bank.pick(any(), any(), anyInt(), any(), any(), anyLong())).thenThrow(new InterviewProblemService.Preparing());
        var v = begin(30);
        assertEquals("PREPARING", v.status());
        assertNull(v.deadlineAt());
        doReturn(stored).when(bank).pick(any(), any(), anyInt(), any(), any(), anyLong());
        assertEquals("ACTIVE", service.view(USER, v.id()).status(), "the next poll starts it");
    }

    @Test void whenTimeIsUpTheInterviewEndsAndRefusesFurtherWork() {
        var v = begin(30);
        clock.advance(1800 + InterviewService.GRACE_SECONDS + 1);
        assertThrows(ResponseStatusException.class, () -> service.run(USER, v.id(), solved()));
        var after = service.view(USER, v.id());
        assertEquals("COMPLETED", after.status());
        assertEquals("timeout", after.endReason());
        assertNull(after.current());
    }

    @Test void endingEarlyKeepsWhatWasDone() {
        var v = begin(30);
        var after = service.end(USER, v.id());
        assertEquals("COMPLETED", after.status());
        assertEquals("ended", after.endReason());
        assertEquals(1, after.questions().size());
        verify(reports).schedule(v.id());
    }

    @Test void runChecksTheSamplesAndRecordsAnEventAndASnapshot() {
        var v = begin(30);
        var wrong = service.run(USER, v.id(), null);                     // the starter returns 0
        assertEquals(0, wrong.get("passed"));
        var right = service.run(USER, v.id(), solved());
        assertEquals(2, right.get("passed"));
        assertEquals("Run: 2 of 2 sample tests passed", right.get("summary"));
        var after = service.view(USER, v.id());
        assertEquals(2, after.current().runs());
        assertTrue(after.messages().stream().anyMatch(m -> m.kind().equals("run")));
        assertEquals(2, snapshots.count());
    }

    @SuppressWarnings("unchecked")
    @Test void submitSolvesOnlyWhenEveryHiddenTestPassesAndNeverRevealsAHiddenTest() {
        var v = begin(30);
        var bad = service.submit(USER, v.id(), null);
        assertEquals(false, bad.get("allPassed"));
        String json = Json.write(bad);
        assertFalse(json.contains("maximum at the start"), "hidden test names are not shown");
        for (var f : (List<Map<String, Object>>) bad.get("failures"))
            if (f.get("name").toString().startsWith("Hidden test")) assertEquals("", f.get("message"), "a hidden test's expected value is never shown");
        assertFalse(service.view(USER, v.id()).current().solved());
        var good = service.submit(USER, v.id(), solved());
        assertEquals(true, good.get("allPassed"));
        var after = service.view(USER, v.id());
        assertTrue(after.current().solved());
        assertEquals(9, after.current().bestPassed());
    }

    @Test void aSubmissionThatTooSlowIsReportedAsATimeLimitNotAWrongAnswer() {
        var v = begin(30);
        String slow = "public class Solution { public int maxOf(int[] a) { int m = Integer.MIN_VALUE; for (int i = 0; i < a.length; i++) for (int j = 0; j < a.length; j++) m = Math.max(m, a[i]); return m; } }";
        var r = service.submit(USER, v.id(), Map.of("Solution.java", slow));
        assertEquals(false, r.get("allPassed"));
        assertTrue(Json.write(r).contains("Time limit exceeded"));
    }

    @Test void aCustomExpressionIsRunAgainstTheCandidatesCodeAndItsValuePrinted() {
        var v = begin(30);
        var r = service.custom(USER, v.id(), solved(), "new Solution().maxOf(new int[]{3, 9, 2})");
        assertEquals(true, r.get("compiled"));
        assertEquals("9", r.get("stdout").toString().strip());
        var starter = service.custom(USER, v.id(), null, "new Solution().maxOf(new int[]{3, 9, 2});");
        assertEquals("0", starter.get("stdout").toString().strip(), "a trailing semicolon is fine, and the starter returns 0");
    }

    @Test void severalStatementsRunAsWrittenAndAnArrayIsPrintedReadably() {
        var v = begin(30);
        var r = service.custom(USER, v.id(), solved(), "int[] a = {1, 2};\nSystem.out.println(new Solution().maxOf(a));\nSystem.out.println(Main.show(a));");
        assertEquals("2\n[1, 2]", r.get("stdout").toString().strip());
        var broken = service.custom(USER, v.id(), solved(), "new Solution().nope(1)");
        assertEquals(false, broken.get("compiled"));
        assertThrows(ResponseStatusException.class, () -> service.custom(USER, v.id(), solved(), "  "));
    }

    @Test void onlyTheSolutionFileCanBeChanged() {
        var v = begin(30);
        InterviewProblem p = stored;
        var files = service.sanitize(p, Map.of("Solution.java", "class Solution {}", "Evil.java", "class Evil {}"));
        assertEquals(Set.of("Solution.java"), files.keySet());
        assertEquals("class Solution {}", files.get("Solution.java"));
    }

    @Test void aMessageGoesToTheInterviewerWithTheCodeAndTheReplyIsStored() {
        var v = begin(30);
        var after = service.message(USER, v.id(), "Can the array be empty?", false, solved());
        verify(interviewer).reply(any(), any(), any(), any(), eq("Can the array be empty?"), eq(false), argThat((Map<String, String> m) -> m.get("Solution.java").equals(InterviewProblemServiceTest.REFERENCE)), anyLong(), eq(1), any(), any());
        var roles = after.messages().stream().map(InterviewViews.Message::role).toList();
        assertEquals(List.of("interviewer", "candidate", "interviewer"), roles);
        assertEquals("What is your approach?", after.messages().get(2).text());
    }

    @Test void aHintReplyCountsAgainstTheCandidate() {
        when(interviewer.reply(any(), any(), any(), any(), anyString(), anyBoolean(), any(), anyLong(), anyInt(), any(), any()))
                .thenReturn(new InterviewerService.Reply("Think about what you need to remember as you scan.", true, "approach", true));
        var v = begin(30);
        var after = service.message(USER, v.id(), "I'm stuck, can I have a hint?", true, null);
        assertEquals(1, after.current().hintsUsed());
        assertTrue(after.messages().get(1).spoken(), "a spoken message is marked so the transcript can say so");
        assertEquals("hint", after.messages().get(2).kind());
    }

    @Test void checkInsAppearOnceAtHalfwayAndWithFiveMinutesLeft() {
        var v = begin(45);
        clock.advance(23 * 60);
        assertTrue(service.view(USER, v.id()).messages().stream().anyMatch(m -> m.text().contains("halfway")));
        service.view(USER, v.id());
        assertEquals(1, service.view(USER, v.id()).messages().stream().filter(m -> m.text().contains("halfway")).count(), "only once");
        clock.advance(17 * 60);
        assertTrue(service.view(USER, v.id()).messages().stream().anyMatch(m -> m.text().contains("five minutes")));
    }

    @Test void nobodyElseCanReadOrChangeAnInterview() {
        var v = begin(30);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> service.view(99L, v.id())).getStatusCode());
        assertThrows(ResponseStatusException.class, () -> service.message(99L, v.id(), "hi", false, null));
        assertThrows(ResponseStatusException.class, () -> service.end(99L, v.id()));
    }

    @Test void theLastNextEndsTheInterview() {
        var v = begin(30);
        var after = service.next(USER, v.id());
        assertEquals("COMPLETED", after.status());
        assertEquals("finished", after.endReason());
    }

    @Test void nextMovesToTheNextProblem() {
        var v = begin(45);
        InterviewProblem second = InterviewProblemServiceTest.problem();
        second.title = "Second problem"; second.validated = true; second.contentVersion = 1; second.testNamesJson = stored.testNamesJson;
        second = problems.save(second);
        when(bank.pick(any(), any(), anyInt(), any(), any(), anyLong())).thenReturn(second);
        var after = service.next(USER, v.id());
        assertEquals("ACTIVE", after.status());
        assertEquals(1, after.current().index());
        assertEquals("Second problem", after.current().problem().title());
    }

    @Test void thePlanIsDistinctTopicsInAMixedInterviewAndOneTopicOtherwise() {
        var mixed = InterviewService.plan(null, new int[]{1, 2, 3}, Map.of());
        assertEquals(3, mixed.stream().map(m -> m.get("topic")).distinct().count());
        var one = InterviewService.plan(Topic.TREES, new int[]{1, 2}, Map.of());
        assertTrue(one.stream().allMatch(m -> m.get("topic").equals("trees")));
        var seen = Map.of("arrays-hashing", 5, "two-pointers", 5);
        var favours = InterviewService.plan(null, new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11}, seen);
        assertFalse(favours.subList(0, 11).stream().limit(3).anyMatch(m -> m.get("topic").equals("arrays-hashing")), "topics already practised come last");
    }

    private InterviewProblem second() {
        InterviewProblem second = InterviewProblemServiceTest.problem();
        second.title = "Second problem"; second.validated = true; second.contentVersion = 1; second.testNamesJson = stored.testNamesJson;
        return problems.save(second);
    }

    @Test void theCandidateCanSwitchBackToAnEarlierProblemAndFindTheirCodeThere() {
        var v = begin(45);
        service.saveCode(USER, v.id(), solved());
        doReturn(second()).when(bank).pick(any(), any(), anyInt(), any(), any(), anyLong());
        service.next(USER, v.id());
        var back = service.switchTo(USER, v.id(), 0, Map.of("Solution.java", "// work on problem two"));
        assertEquals(0, back.current().index());
        assertEquals("Tallest tower", back.current().problem().title());
        assertEquals(InterviewProblemServiceTest.REFERENCE, back.current().files().get("Solution.java"), "problem one keeps its own code");
        var again = service.switchTo(USER, v.id(), 1, solved());
        assertEquals("// work on problem two", again.current().files().get("Solution.java"), "and problem two keeps its code too");
    }

    @Test void switchingIsRecordedSoTheInterviewerCanTellWhichProblemWasBeingDiscussed() {
        var v = begin(45);
        doReturn(second()).when(bank).pick(any(), any(), anyInt(), any(), any(), anyLong());
        service.next(USER, v.id());
        var after = service.switchTo(USER, v.id(), 0, null);
        var switches = after.messages().stream().filter(m -> m.kind().equals("switch")).toList();
        assertEquals(1, switches.size(), "going on with Next is not a switch, going back is");
        assertTrue(switches.get(0).text().contains("problem 1 of 2: Tallest tower"));
    }

    @Test void nextAfterGoingBackReturnsToTheProblemAlreadyOpenedInsteadOfPickingAnother() {
        var v = begin(45);
        doReturn(second()).when(bank).pick(any(), any(), anyInt(), any(), any(), anyLong());
        service.next(USER, v.id());
        service.switchTo(USER, v.id(), 0, null);
        var forward = service.next(USER, v.id());
        assertEquals(1, forward.current().index());
        assertEquals("Second problem", forward.current().problem().title());
        verify(bank, times(2)).pick(any(), any(), anyInt(), any(), any(), anyLong());   // once at the start, once for problem two: not again
    }

    @Test void aProblemNotYetOpenedCannotBeSwitchedTo() {
        var v = begin(45);
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> service.switchTo(USER, v.id(), 1, null)).getStatusCode());
    }

    @Test void timeOnEachProblemOnlyCountsWhileTheCandidateIsOnIt() {
        var v = begin(45);
        clock.advance(300);                                     // 5 minutes on problem one
        doReturn(second()).when(bank).pick(any(), any(), anyInt(), any(), any(), anyLong());
        service.next(USER, v.id());
        clock.advance(600);                                     // 10 minutes on problem two
        service.switchTo(USER, v.id(), 0, null);
        clock.advance(60);                                      // 1 more minute on problem one
        service.end(USER, v.id());
        var qs = questions.findBySessionIdOrderByIdx(v.id());
        assertEquals(360, qs.get(0).spentSeconds);
        assertEquals(600, qs.get(1).spentSeconds);
        assertNull(qs.get(0).enteredAt);
    }

    @Test void theInterviewerIsToldAboutEveryProblemAndWhichOneIsCurrent() {
        var v = begin(45);
        doReturn(second()).when(bank).pick(any(), any(), anyInt(), any(), any(), anyLong());
        service.next(USER, v.id());
        service.message(USER, v.id(), "Is the array sorted?", false, null);
        var overview = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(interviewer).reply(any(), any(), any(), any(), eq("Is the array sorted?"), anyBoolean(), any(), anyLong(), eq(2), overview.capture(), any());
        @SuppressWarnings("unchecked") List<InterviewerPrompts.Overview> all = overview.getValue();
        assertEquals(2, all.size());
        assertEquals("Tallest tower", all.get(0).title());
        assertFalse(all.get(0).current());
        assertEquals("Second problem", all.get(1).title());
        assertTrue(all.get(1).current(), "the problem the candidate is on is marked");
    }

    /** Spring needs to know which of two constructors to use; tests build the service by hand, so this is the guard that the app can start. */
    @Test void springCanChooseAConstructor() {
        long marked = java.util.Arrays.stream(InterviewService.class.getDeclaredConstructors())
                .filter(c -> c.isAnnotationPresent(org.springframework.beans.factory.annotation.Autowired.class)).count();
        assertEquals(1, marked);
    }

    // ---- the shared notes pad ----
    @Test void theCandidateWritesAnEditsAndDeletesTheirOwnNotes() {
        var v = begin(30);
        var pad = service.addNote(USER, v.id(), "two pointers, O(n)", "note", null);
        assertEquals(1, pad.size());
        assertEquals("you", pad.get(0).author());
        assertEquals("note", pad.get(0).kind());
        Long id = pad.get(0).id();
        pad = service.addNote(USER, v.id(), "[2,7,11] target 9", "dryrun", null);
        assertEquals("dryrun", pad.get(1).kind());
        pad = service.editNote(USER, v.id(), id, "two pointers on a sorted array");
        assertEquals("two pointers on a sorted array", pad.get(0).text());
        pad = service.addNote(USER, v.id(), "why not a map?", "reply", id);
        assertEquals(3, pad.size());
        pad = service.deleteNote(USER, v.id(), id);
        assertEquals(1, pad.size(), "deleting a note takes its thread with it");
        assertEquals("dryrun", pad.get(0).kind());
        assertEquals(1, service.view(USER, v.id()).current().notes().size(), "the pad comes with the session view");
    }

    @Test void notesBelongToTheirOwnerAndHaveLimits() {
        var v = begin(30);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> service.addNote(99L, v.id(), "x", "note", null)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> service.addNote(USER, v.id(), "x".repeat(4_001), "note", null)).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> service.addNote(USER, v.id(), "hi", "reply", 12345L)).getStatusCode());
        for (int i = 0; i < 40; i++) service.addNote(USER, v.id(), "n" + i, "note", null);
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> service.addNote(USER, v.id(), "one more", "note", null)).getStatusCode());
    }

    @Test void theInterviewersBlocksAreReadOnlyForTheCandidate() {
        var v = begin(30);
        when(interviewer.reply(any(), any(), any(), any(), anyString(), anyBoolean(), any(), anyLong(), anyInt(), any(), any()))
                .thenReturn(new InterviewerService.Reply("Try this example on your notes.", false, "approach", true,
                        List.of(new InterviewerService.NoteAction("add", null, "dryrun", "Trace [3,1,4] with k=2", null))));
        var after = service.message(USER, v.id(), "Let me write down my idea", false, null);
        var block = after.current().notes().get(0);
        assertEquals("sam", block.author());
        assertEquals("dryrun", block.kind());
        assertEquals("todo", block.status());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> service.editNote(USER, v.id(), block.id(), "changed")).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> service.deleteNote(USER, v.id(), block.id())).getStatusCode());
        var pad = service.addNote(USER, v.id(), "[3,1,4] -> window sums 4, 5", "reply", block.id());
        assertEquals("answered", pad.get(0).status(), "replying to the interviewer's dry run marks it answered");
    }

    @Test void theInterviewerChecksADryRunAndAnswersInTheThread() {
        var v = begin(30);
        var block = service.addNote(USER, v.id(), "[1,2] k=1", "dryrun", null).get(0);
        when(interviewer.reply(any(), any(), any(), any(), anyString(), anyBoolean(), any(), anyLong(), anyInt(), any(), any()))
                .thenReturn(new InterviewerService.Reply("Your trace has a slip in step two.", false, "coding", true,
                        List.of(new InterviewerService.NoteAction("reply", block.id(), null, "Step 2: left should still be 0 here.", "retry"),
                                new InterviewerService.NoteAction("reply", 987654L, null, "a block that does not exist", null))));
        var pad = service.message(USER, v.id(), "check my dry run", false, null).current().notes();
        assertEquals(2, pad.size(), "the action on a block that does not exist is dropped");
        assertEquals("retry", pad.get(0).status());
        assertEquals("sam", pad.get(1).author());
        assertEquals(block.id(), pad.get(1).parentId());
        assertEquals("[1,2] k=1", pad.get(0).text(), "the candidate's own text is never rewritten");
    }

    @Test void theInterviewerSeesThePadAndMayReviseOnlyItsOwnBlocks() {
        var v = begin(30);
        var mine = service.addNote(USER, v.id(), "my note", "note", null).get(0);
        var captor = org.mockito.ArgumentCaptor.forClass(List.class);
        service.message(USER, v.id(), "hello", false, null);
        verify(interviewer).reply(any(), any(), any(), any(), eq("hello"), anyBoolean(), any(), anyLong(), anyInt(), any(), captor.capture());
        assertEquals(1, captor.getValue().size());
        when(interviewer.reply(any(), any(), any(), any(), anyString(), anyBoolean(), any(), anyLong(), anyInt(), any(), any()))
                .thenReturn(new InterviewerService.Reply("ok", false, "coding", true,
                        List.of(new InterviewerService.NoteAction("revise", mine.id(), null, "overwritten!", null))));
        var pad = service.message(USER, v.id(), "again", false, null).current().notes();
        assertEquals("my note", pad.get(0).text(), "revise only works on the interviewer's own blocks");
    }

    @Test void notesAreOnlyForTheQuestionBeingWorkedOn() {
        var v = begin(30);
        service.addNote(USER, v.id(), "on the first question", "note", null);
        service.end(USER, v.id());
        assertThrows(ResponseStatusException.class, () -> service.addNote(USER, v.id(), "too late", "note", null));
    }
}
