package com.codeway.service;

import com.codeway.domain.Challenge;
import com.codeway.runner.Lang;
import com.codeway.runner.RunResult;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Hints that read the learner's own code. The model is given what a human tutor would look at: the brief, the learner's files (with
 * line numbers, and which ones they have not touched yet), what the checks say about that code right now, the reference solution (which the
 * learner never sees) and the hints already given. It is told to find the one thing that is actually wrong and say where, instead of
 * encouraging in general terms. The three levels differ in how much is said about that same problem: where, why, and the fix.
 */
final class HintCoach {
    private HintCoach() {}

    private static final int FILE_CHARS = 6000, REFERENCE_CHARS = 5000, FAILURES = 8;

    static String system(Lang lang, int level) {
        String depth = switch (level) {
            case 1 -> """
                    LEVEL 1, NUDGE. Say where the problem is (file and method) and ask ONE guiding question about that exact mistake, one that makes the learner look at the line
                    and see it themselves (for example what happens when that line runs, or what a call returns). No code, no corrected line. At most 3 sentences.""";
            case 2 -> """
                    LEVEL 2, EXPLAIN. Say what the learner's code does now, why that is not what the exercise needs, and what it should do instead, in plain words. Quote the
                    learner's own offending line in backticks. Describe the fix in words; do not write the corrected line. At most 5 sentences.""";
            default -> """
                    LEVEL 3, FIX. Show the corrected version of just that spot: a short """ + lang.label + """
                     code block (at most 8 lines) with the learner's own names, then one sentence on why it works. Do not write the rest of the solution.""";
        };
        return """
                You are a careful programming tutor who reads a learner's code before answering. You will be given the exercise, the learner's files with line numbers,
                what the checks say about that code right now, a reference solution the learner cannot see, and the hints already given.

                How to work:
                1. Compare the learner's code with the requirements and the reference, file by file and line by line. Read the logic, not just the names.
                2. Choose the ONE problem to fix first: a compile error; else code that is written but wrong (a method that calls itself forever, a wrong return value,
                   a wrong condition, a forgotten field or assignment, the wrong class created); else a requirement not started (a file still unchanged, a TODO still there).
                3. Tell the learner about THAT problem in THIS code. Be specific: name the file and method, and refer to their actual lines.

                Rules:
                - Never open with praise or filler and never use "great job", "nice", "well done", "you're almost there" or "keep going". Do not praise at all unless the
                  checks show something newly fixed, and then one short factual clause is enough.
                - Do not explain a step the learner has already done correctly. The check results tell you what already works.
                - Never invent a problem. If every check passes and the code meets the requirements, say so plainly and tell them to submit; if you cannot tell, say what to look at.
                - If an earlier hint pointed at something and the code no longer has that problem, move on to the next problem; do not repeat the earlier hint.
                - Never quote the reference solution or the check code, and never say a reference exists. It is only for your understanding.
                - Match the depth of the level below exactly; a higher level says MORE about the same problem, never a different generic lecture about the pattern.
                - Markdown is allowed. Begin with a bold location line in the form: **`File` → `method()`** (or **`File`** when it is about the whole file), then the hint.

                """ + depth;
    }

    static String user(Challenge ch, Map<String, String> files, RunResult run, String clientFailures, List<String> earlier) {
        Lang lang = Lang.of(ch.language);
        StringBuilder sb = new StringBuilder("EXERCISE:\n").append(cut(ch.descriptionMd, 5000)).append("\n\n");
        sb.append("WHAT THE CHECKS SAY RIGHT NOW (the learner's current code was just run):\n").append(checks(run, clientFailures)).append("\n\n");

        Map<String, String> starter = Json.files(ch.starterFilesJson);
        sb.append("THE LEARNER'S FILES (line numbers added):\n");
        if (files == null || files.isEmpty()) sb.append("(none sent)\n");
        else files.forEach((name, text) -> {
            if (Boolean.TRUE.equals(ch.mainLocked) && name.equals(lang.mainFile)) return;       // provided and read-only: nothing for the learner to fix there
            sb.append("--- ").append(name).append(status(text, starter.get(name))).append("\n").append(numbered(cut(text == null ? "" : text, FILE_CHARS))).append("\n");
        });

        sb.append("\nREFERENCE SOLUTION (the learner cannot see it; for your understanding only, never quote it):\n");
        Json.files(ch.referenceSolutionJson).forEach((name, text) -> {
            if (name.equals(lang.testFile)) return;
            if (Boolean.TRUE.equals(ch.mainLocked) && name.equals(lang.mainFile)) return;
            sb.append("--- ").append(name).append("\n").append(cut(text, REFERENCE_CHARS)).append("\n");
        });

        if (!earlier.isEmpty()) {
            sb.append("\nHINTS ALREADY GIVEN IN THIS ATTEMPT (oldest first):\n");
            for (int i = 0; i < earlier.size(); i++) sb.append(i + 1).append(". ").append(cut(earlier.get(i), 700)).append("\n");
        }
        return sb.toString();
    }

    /** The check results as plain facts: did it compile, which checks fail and why. */
    static String checks(RunResult r, String clientFailures) {
        if (r == null) return clientFailures != null && !clientFailures.isBlank()
                ? "(could not run just now) The learner's latest results:\n" + cut(clientFailures, 1500)
                : "(not available: the checks could not be run, so judge from the code)";
        if (!r.compiled()) {
            String errs = r.diagnostics().stream().filter(d -> "error".equalsIgnoreCase(d.severity())).limit(5)
                    .map(d -> "- " + (d.file() == null || d.file().isBlank() ? "" : d.file() + (d.line() > 0 ? ":" + d.line() : "") + " ") + d.message())
                    .collect(Collectors.joining("\n"));
            return "The code does NOT compile:\n" + (errs.isBlank() ? cut(r.stderr() == null ? "" : r.stderr(), 600) : errs);
        }
        if (r.tests().isEmpty()) return "The code compiles but the checks did not run to completion" + (r.timedOut() ? " (it ran for too long: look for a loop or a call that never ends)." : ". " + cut(r.stderr() == null ? "" : r.stderr(), 600));
        var failing = r.tests().stream().filter(t -> !t.passed()).toList();
        StringBuilder sb = new StringBuilder("The code compiles. ").append(r.passed()).append(" of ").append(r.total()).append(" checks pass.");
        if (failing.isEmpty()) return sb.append(" Every check passes.").toString();
        sb.append(" Failing:\n");
        failing.stream().limit(FAILURES).forEach(t -> sb.append("- ").append(t.name()).append(t.message() == null || t.message().isBlank() ? "" : ": " + cut(t.message(), 220)).append("\n"));
        if (failing.size() > FAILURES) sb.append("- and ").append(failing.size() - FAILURES).append(" more\n");
        return sb.toString().stripTrailing();
    }

    /** " (unchanged from the starter, N TODO left)" or " (edited, N TODO left)" so an untouched file is obvious. */
    static String status(String text, String starter) {
        int todos = count(text, "TODO");
        boolean same = starter != null && squash(text).equals(squash(starter));
        if (same) return " (UNCHANGED from the starter" + (todos > 0 ? ", " + todos + " TODO still there" : "") + ")";
        return " (edited" + (todos > 0 ? ", " + todos + " TODO comment" + (todos > 1 ? "s" : "") + " still there, which may be stale" : "") + ")";
    }

    /** Used when the AI is unavailable: still says something true about the learner's code, from the check results. */
    static String fallback(int level, RunResult r, List<String> stored) {
        if (r != null && !r.compiled()) {
            var d = r.diagnostics().stream().filter(x -> "error".equalsIgnoreCase(x.severity())).findFirst();
            if (d.isPresent()) return "Your code does not compile yet: " + (d.get().file().isBlank() ? "" : "`" + d.get().file() + (d.get().line() > 0 ? "`, line " + d.get().line() + ": " : "`: ") ) + d.get().message();
        }
        if (r != null && r.compiled() && !r.tests().isEmpty()) {
            var failing = r.tests().stream().filter(t -> !t.passed()).toList();
            if (failing.isEmpty()) return "Every check passes. Nothing is wrong with the code: submit it.";
            var t = failing.get(0);
            return switch (level) {
                case 1 -> "Start with this failing check: \"" + t.name() + "\". Which of your methods does it exercise, and what does that method return or print?";
                case 2 -> "The check \"" + t.name() + "\" fails" + (t.message() == null || t.message().isBlank() ? "." : ": " + cut(t.message(), 220));
                default -> level - 1 < stored.size() ? stored.get(level - 1) : "Make the check \"" + t.name() + "\" pass first, then run the checks again.";
            };
        }
        if (level - 1 < stored.size()) return stored.get(level - 1);
        return "Re-read the requirements and compare each one with your code. Which one does your code not satisfy yet?";
    }

    private static String numbered(String text) {
        String[] lines = text.split("\\R", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) sb.append(String.format("%3d| ", i + 1)).append(lines[i]).append("\n");
        return sb.toString();
    }

    private static int count(String text, String what) {
        if (text == null) return 0;
        int n = 0, i = 0;
        while ((i = text.indexOf(what, i)) >= 0) { n++; i += what.length(); }
        return n;
    }

    private static String squash(String s) { return s == null ? "" : s.replaceAll("\\s+", " ").strip(); }
    private static String cut(String s, int max) { return s == null ? "" : s.length() > max ? s.substring(0, max) + "…" : s; }
}
