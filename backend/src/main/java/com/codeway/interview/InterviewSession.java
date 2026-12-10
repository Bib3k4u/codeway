package com.codeway.interview;

import jakarta.persistence.*;
import java.time.Instant;

/** One mock interview. The clock is the server's: {@code deadlineAt} is set when the first problem is ready and never moves. */
@Entity @Table(name = "interview_sessions", indexes = @Index(name = "ix_interview_session_user", columnList = "userId,createdAt"))
public class InterviewSession {
    public static final String PREPARING = "PREPARING", ACTIVE = "ACTIVE", COMPLETED = "COMPLETED", CANCELLED = "CANCELLED";

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long userId;
    public String mode;                  // mixed | topic
    public String topic;                 // Topic.id when mode is topic
    public int durationMin;
    public String status = PREPARING;
    public int currentIndex;             // index of the question being worked on
    @Column(columnDefinition = "text") public String planJson;   // [{topic, difficulty}] one entry per question
    public Instant createdAt = Instant.now();
    public Instant startedAt;
    public Instant deadlineAt;
    public Instant endedAt;
    public String endReason;             // finished | ended | timeout
    public int aiCalls;                  // interviewer replies paid for, against the per-interview budget
    public boolean halfwayNoted;
    public boolean fiveMinutesNoted;
    public Double overallScore;
    public String verdict;               // from the report, kept as a column so history can be filtered by it
    @Column(columnDefinition = "text") public String reportJson;
}
