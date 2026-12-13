package com.codeway.interview;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * An original, AI-written coding-interview problem, checked against a reference solution before it is stored. Shared by every
 * learner (one bank); who has seen which is kept per interview question. The solution, the approach notes and the hidden tests
 * never leave the server.
 */
@Entity @Table(name = "interview_problems", indexes = @Index(name = "ix_interview_problem_topic", columnList = "topic,difficulty"))
public class InterviewProblem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String topic;                 // Topic.id
    public int difficulty;               // 1 easy, 2 medium, 3 hard
    public String title;
    public int expectedMinutes;
    @Column(columnDefinition = "text") public String statementMd;       // the problem as the candidate reads it, constraints included
    @Column(columnDefinition = "text") public String examplesJson;      // [{input, output, explanation}]
    @Column(columnDefinition = "text") public String starterFilesJson;  // {path: content}
    @Column(columnDefinition = "text") public String sampleTestsJson;   // {TestMain.java: ...} what Run executes
    @Column(columnDefinition = "text") public String hiddenTestsJson;   // {TestMain.java: ...} what Submit executes (includes the samples)
    @Column(columnDefinition = "text") public String referenceJson;     // {path: content}
    @Column(columnDefinition = "text") public String notesJson;         // interviewer-only: {approach, optimalTime, optimalSpace, bruteForce, pitfalls[], followUps[], hints[]}
    @Column(columnDefinition = "text") public String testNamesJson;
    public int sampleCount;
    public int hiddenCount;
    public boolean validated;
    public Integer contentVersion;
    public String angle;                 // the kind of problem within the topic (ProblemAngles key); null for problems made before angles existed
    public Instant createdAt = Instant.now();
}
