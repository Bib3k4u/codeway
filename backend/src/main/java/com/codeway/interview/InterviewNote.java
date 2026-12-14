package com.codeway.interview;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * One entry of the shared notes pad of a problem. The candidate and the interviewer both write on it: a BLOCK (parentId null) is a free note or a
 * dry run, and a REPLY (parentId set) sits in that block's thread, which is how the interviewer corrects the candidate's note and how the candidate
 * answers a dry run the interviewer set. Each side edits only what it wrote.
 */
@Entity @Table(name = "interview_notes", indexes = @Index(name = "ix_interview_note_question", columnList = "questionId,id"))
public class InterviewNote {
    public static final String YOU = "you", SAM = "sam";
    public static final String NOTE = "note", DRYRUN = "dryrun", REPLY = "reply";
    /** Dry run states: the interviewer sets TODO, answering moves it to ANSWERED, the interviewer then marks it CHECKED or asks for another look (RETRY). */
    public static final String TODO = "todo", ANSWERED = "answered", CHECKED = "checked", RETRY = "retry";

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long sessionId;
    public Long questionId;
    public Long parentId;                // null for a block, the block's id for a reply
    public String author;                // you | sam
    public String kind;                  // note | dryrun | reply
    @Column(columnDefinition = "text") public String text;
    public String status;                // dry run blocks only
    public Instant createdAt = Instant.now();
    public Instant updatedAt = Instant.now();
}
