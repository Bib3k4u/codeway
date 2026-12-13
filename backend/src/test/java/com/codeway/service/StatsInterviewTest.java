package com.codeway.service;

import com.codeway.interview.InterviewQuestionRepo;
import com.codeway.repo.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** Problems solved in a mock interview fill the same calendar and keep the same streak as correct submissions. */
class StatsInterviewTest {
    private Map<String, Object> stats(List<Instant> solvedTimes) {
        AttemptRepo attempts = mock(AttemptRepo.class);
        when(attempts.findByUserId(7L)).thenReturn(List.of());
        InterviewQuestionRepo interviews = mock(InterviewQuestionRepo.class);
        when(interviews.solvedTimes(7L)).thenReturn(solvedTimes);
        UserRepo users = mock(UserRepo.class);
        when(users.findById(7L)).thenReturn(Optional.empty());
        return new StatsService(attempts, mock(EventRepo.class), mock(ChallengeRepo.class), mock(MasteryRepo.class), users, new ConceptCatalog(), interviews).stats(7L, "java", 0);
    }

    @SuppressWarnings("unchecked")
    @Test void interviewSolvesCountOnTheirDayAndExtendTheStreak() {
        Instant now = Instant.now();
        var out = stats(List.of(now, now.minus(1, ChronoUnit.DAYS), now.minus(1, ChronoUnit.DAYS), now.minus(2, ChronoUnit.DAYS), now.minus(10, ChronoUnit.DAYS)));
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        var days = (Map<String, Integer>) out.get("days");
        assertThat(days.get(today.toString())).isEqualTo(1);
        assertThat(days.get(today.minusDays(1).toString())).isEqualTo(2);
        assertThat(out.get("currentStreak")).isEqualTo(3);                       // today, yesterday and the day before
        assertThat(out.get("longestStreak")).isEqualTo(3);
        assertThat(out.get("activeToday")).isEqualTo(1);
        assertThat(out.get("interviewSolved")).isEqualTo(5);
        assertThat((Map<String, Integer>) out.get("interviewDays")).isEqualTo(days);   // no practice attempts here, so the interview share is all of it
    }

    @Test void noInterviewSolvesChangesNothing() {
        var out = stats(List.of());
        assertThat(out.get("currentStreak")).isEqualTo(0);
        assertThat(out.get("interviewSolved")).isEqualTo(0);
    }
}
