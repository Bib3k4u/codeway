package com.codeway.interview;

import jakarta.persistence.*;
import java.time.Instant;

/** One line of the interview transcript. Together with the snapshots it is the interviewer's memory and the report's evidence. */
@Entity @Table(name = "interview_messages", indexes = @Index(name = "ix_interview_message_session", columnList = "sessionId,id"))
public class InterviewMessage {
    public static final String INTERVIEWER = "interviewer", CANDIDATE = "candidate", EVENT = "event";

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long sessionId;
    public Long questionId;
    public String role;                  // interviewer | candidate | event (run and submit results, shown as notes)
    public String kind;                  // chat | hint | checkin | run | submit | intro
    @Column(columnDefinition = "text") public String content;
    public boolean spoken;               // the candidate said it (speech to text) rather than typed it
    public Instant createdAt = Instant.now();
}
