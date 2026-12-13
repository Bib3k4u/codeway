package com.codeway.interview;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;

public interface InterviewQuestionRepo extends JpaRepository<InterviewQuestion, Long> {
    List<InterviewQuestion> findBySessionIdOrderByIdx(Long sessionId);
    List<InterviewQuestion> findByUserId(Long userId);

    /** When each problem this learner solved in an interview was solved (for the streak and calendar); older rows without a time fall back to when they ended or began. */
    @Query("select coalesce(q.solvedAt, q.finishedAt, q.startedAt) from InterviewQuestion q where q.userId = :userId and q.solved = true")
    List<Instant> solvedTimes(@Param("userId") Long userId);
}
