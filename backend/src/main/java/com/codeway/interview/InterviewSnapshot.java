package com.codeway.interview;

import jakarta.persistence.*;
import java.time.Instant;

/** The candidate's code at a moment that matters (a message, a run, a submit), kept only when it changed. */
@Entity @Table(name = "interview_snapshots", indexes = @Index(name = "ix_interview_snapshot_question", columnList = "questionId,id"))
public class InterviewSnapshot {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long questionId;
    public String trigger;               // message | run | submit
    @Column(columnDefinition = "text") public String filesJson;
    @Column(columnDefinition = "text") public String summary;     // e.g. "Run: 2 of 3 passed"
    public Instant createdAt = Instant.now();
}
