package com.codeway.interview;

import java.util.List;
import java.util.Map;

/** What the API returns. Nothing here carries the reference solution, the interviewer's notes or the hidden tests. */
public final class InterviewViews {
    private InterviewViews() {}

    public record Problem(String title, String topic, String topicLabel, int difficulty, int expectedMinutes, String statementMd,
                          Object examples, Map<String, String> starterFiles, int sampleTests, int hiddenTests) {}

    public record Message(Long id, String role, String kind, String text, boolean spoken, long at) {}

    public record Question(int index, String title, String topicLabel, int difficulty, boolean solved, int hintsUsed, int runs, int submits,
                           int testsPassed, int testsTotal, Object score) {}

    /** One entry of the shared notes pad: a block (parentId null) or a reply in a block's thread. */
    public record Note(Long id, Long parentId, String author, String kind, String text, String status, long at) {}

    public record Current(int index, Problem problem, Map<String, String> files, Object lastRun, int hintsUsed, int runs, int submits, boolean solved,
                          int bestPassed, int bestTotal, List<Note> notes) {}

    public record Session(Long id, String status, String mode, String topic, String topicLabel, int durationMin, int questionCount,
                          long serverNow, Long deadlineAt, Long endedAt, String endReason, Current current, List<Question> questions,
                          List<Message> messages, boolean interviewerOnline, Object report, Double overallScore) {}

    public record Allowance(int used, int limit) {}

    public record Preset(int minutes, int questions) {}

    public record Catalog(List<Map<String, String>> topics, List<Preset> presets, Allowance today, Long activeInterviewId) {}
}
