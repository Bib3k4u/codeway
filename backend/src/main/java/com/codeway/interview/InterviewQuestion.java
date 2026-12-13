package com.codeway.interview;

import jakarta.persistence.*;
import java.time.Instant;

/** A problem asked in an interview, with everything the candidate did on it. */
@Entity @Table(name = "interview_questions", indexes = {
        @Index(name = "ix_interview_question_session", columnList = "sessionId,idx"),
        @Index(name = "ix_interview_question_user", columnList = "userId,problemId")})
public class InterviewQuestion {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long sessionId;
    public Long userId;                  // for "problems this learner has seen"
    public int idx;
    public Long problemId;
    public String topic;
    public int difficulty;
    public Instant startedAt = Instant.now();
    public Instant finishedAt;
    public Integer spentSeconds;         // time on this problem in earlier visits (the candidate can switch between problems)
    public Instant enteredAt;            // when the current visit began; null while the candidate is on another problem
    @Column(columnDefinition = "text") public String filesJson;        // the candidate's latest code
    @Column(columnDefinition = "text") public String lastRunJson;      // what the candidate last saw from Run or Submit
    @Column(columnDefinition = "text") public String lastSubmitJson;     // server only: {passed,total,failed:[names],timedOut}
    public int runs;
    public int submits;
    public int hintsUsed;
    public int testsPassed;              // best hidden-test result so far
    public int testsTotal;
    public boolean solved;               // some submit passed every hidden test
    public Instant solvedAt;             // when it was first solved: counts toward the learner's streak and calendar (null before this was recorded)
    public Integer solvedAtSecond;       // seconds into the question when it was first solved
    @Column(columnDefinition = "text") public String scoreJson;        // rubric result, written when the interview ends

    /** Seconds spent on this problem: earlier visits plus the one under way. */
    public int spent(Instant now) {
        return (spentSeconds == null ? 0 : spentSeconds) + (enteredAt == null ? 0 : (int) Math.max(0, java.time.Duration.between(enteredAt, now).getSeconds()));
    }
}
