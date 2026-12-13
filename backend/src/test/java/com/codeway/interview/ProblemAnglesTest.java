package com.codeway.interview;

import com.codeway.ai.InterviewQuota;
import com.codeway.runner.LocalRunner;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Problems within a topic come in different kinds, so a learner who practises one topic for days does not meet the same problem again and again. */
class ProblemAnglesTest {
    @Test void everyTopicHasSeveralDistinctKinds() {
        for (Topic t : Topic.values()) {
            List<ProblemAngles.Angle> angles = ProblemAngles.of(t);
            assertTrue(angles.size() >= 6, t.id + " has only " + angles.size() + " kinds");
            assertEquals(angles.size(), angles.stream().map(ProblemAngles.Angle::key).collect(Collectors.toSet()).size(), t.id + " has a repeated key");
            for (var a : angles) assertFalse(a.brief().isBlank());
        }
        assertTrue(ProblemAngles.of(Topic.ARRAYS_HASHING).size() >= 15, "Arrays & Hashing is the one practised most");
    }

    @Test void arraysAndHashingIsNotAllIntegerArrays() {
        String all = ProblemAngles.of(Topic.ARRAYS_HASHING).stream().map(ProblemAngles.Angle::brief).collect(Collectors.joining(" "));
        for (String kind : List.of("String", "int[][]", "char[][]", "class", "logs"))
            assertTrue(all.contains(kind), "no kind of problem mentions " + kind);
    }

    @Test void theLeastUsedKindIsChosenAndOnesTheLearnerMetAreAvoided() {
        var angles = ProblemAngles.of(Topic.ARRAYS_HASHING);
        Map<String, Integer> used = new HashMap<>();
        for (var a : angles) used.put(a.key(), 3);
        used.put("grid-matrix", 1); used.put("event-logs", 1);
        Set<String> picked = new HashSet<>();
        Random random = new Random(42);
        for (int i = 0; i < 60; i++) picked.add(ProblemAngles.choose(Topic.ARRAYS_HASHING, used, List.of(), random).key());
        assertEquals(Set.of("grid-matrix", "event-logs"), picked, "only the least used kinds, and both of them over time");
        for (int i = 0; i < 30; i++)
            assertEquals("event-logs", ProblemAngles.choose(Topic.ARRAYS_HASHING, used, List.of("grid-matrix"), random).key(), "a kind the learner has met comes last");
    }

    @Test void thePromptAsksForTheKindAndTheSetting() {
        var angle = ProblemAngles.find(Topic.ARRAYS_HASHING, "grid-matrix").orElseThrow();
        String prompt = ProblemPrompts.user(Topic.ARRAYS_HASHING, 2, "Old title", "", angle, "a bakery");
        assertTrue(prompt.contains(angle.brief()));
        assertTrue(prompt.contains("a bakery"));
        assertTrue(prompt.contains("Old title"));
        assertTrue(prompt.contains("compares arrays by their contents"));
    }

    private static InterviewProblem stored(long id, String angle) {
        InterviewProblem p = InterviewProblemServiceTest.problem();
        p.id = id; p.angle = angle; p.title = "P" + id; p.validated = true; p.contentVersion = InterviewProblemService.CONTENT_VERSION; p.difficulty = 2;
        return p;
    }

    @Test void aStoredProblemOfAKindTheLearnerHasNotMetIsServedFirst() {
        InterviewProblemRepo repo = mock(InterviewProblemRepo.class);
        InterviewProblem a = stored(1, "grid-matrix"), b = stored(2, "event-logs"), c = stored(3, "grid-matrix");
        when(repo.findByTopicAndDifficultyAndValidatedTrue(eq(Topic.ARRAYS_HASHING.id), anyInt())).thenReturn(List.of(a, b, c));
        when(repo.findAllById(anyIterable())).thenReturn(List.of(a));
        var service = new InterviewProblemService(repo, new LocalRunner(), null, new InterviewQuota(10, 10));
        for (int i = 0; i < 20; i++)
            assertEquals(2L, service.pick(7L, Topic.ARRAYS_HASHING, 2, Set.of(1L), Set.of(), 0).id, "the learner has seen a grid problem, so the logs one comes before another grid one");
    }

    @Test void whenEveryKindIsKnownAnUnseenProblemIsStillServed() {
        InterviewProblemRepo repo = mock(InterviewProblemRepo.class);
        InterviewProblem a = stored(1, "grid-matrix"), c = stored(3, "grid-matrix");
        when(repo.findByTopicAndDifficultyAndValidatedTrue(eq(Topic.ARRAYS_HASHING.id), anyInt())).thenReturn(List.of(a, c));
        when(repo.findAllById(anyIterable())).thenReturn(List.of(a));
        var service = new InterviewProblemService(repo, new LocalRunner(), null, new InterviewQuota(10, 10));   // no AI: cannot write a new one
        assertEquals(3L, service.pick(7L, Topic.ARRAYS_HASHING, 2, Set.of(1L), Set.of(), 0).id);
    }

    @Test void oldProblemsWithoutAKindAreNoLongerServed() {
        InterviewProblem old = stored(9, null);
        old.contentVersion = 1;
        assertFalse(InterviewProblemService.current(old));
    }
}
