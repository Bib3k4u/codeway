package com.codeway.service;

import com.codeway.domain.Challenge;
import com.codeway.runner.Lang;
import com.codeway.runner.RunResult;
import com.codeway.runner.RunResult.Diagnostic;
import com.codeway.runner.RunResult.TestResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Hints are written from the learner's own code and the real check results, never from a generic script. */
class HintCoachTest {
    private static Challenge challenge() {
        Challenge c = new Challenge();
        c.language = "java"; c.mainLocked = true; c.descriptionMd = "Make MelodySoundPlayer create a MelodySound.";
        c.starterFilesJson = Json.write(Map.of("Main.java", "public class Main {}", "MelodySoundPlayer.java", "public class MelodySoundPlayer {\\n // TODO 3: write it\\n}"));
        c.referenceSolutionJson = Json.write(Map.of("Main.java", "public class Main {}", "MelodySoundPlayer.java", "public class MelodySoundPlayer { PlayableSound createSound() { return new MelodySound(melody); } }",
                "TestMain.java", "SECRET TEST CODE"));
        return c;
    }

    private static RunResult result(boolean compiled, List<Diagnostic> diags, List<TestResult> tests) {
        return new RunResult(compiled, diags, "", "", tests, false, 0, 1);
    }

    @Test void aCompileErrorIsReportedWithItsFileAndLine() {
        var r = result(false, List.of(new Diagnostic("MelodySoundPlayer.java", 9, "error", "incompatible types: boolean cannot be converted to PlayableSound")), List.of());
        String s = HintCoach.checks(r, null);
        assertTrue(s.contains("does NOT compile") && s.contains("MelodySoundPlayer.java:9") && s.contains("incompatible types"), s);
    }

    @Test void failingChecksAreListedWithTheirMessages() {
        var r = result(true, List.of(), List.of(new TestResult("A", true, null), new TestResult("Melody plays", false, "expected <Success> but got <Sound failed>")));
        String s = HintCoach.checks(r, null);
        assertTrue(s.contains("1 of 2 checks pass") && s.contains("Melody plays: expected <Success>"), s);
        assertTrue(HintCoach.checks(result(true, List.of(), List.of(new TestResult("A", true, null))), null).contains("Every check passes"));
    }

    @Test void whenTheChecksCouldNotRunTheBrowsersLastResultsAreUsed() {
        assertTrue(HintCoach.checks(null, "Melody plays failed").contains("Melody plays failed"));
        assertTrue(HintCoach.checks(null, null).contains("not available"));
    }

    @Test void thePromptHasNumberedCodeAUntouchedMarkerAndTheReferenceButNoTestCodeOrTheLockedMain() {
        var ch = challenge();
        String untouched = "public class MelodySoundPlayer {\\n // TODO 3: write it\\n}";
        String p = HintCoach.user(ch, Map.of("Main.java", "public class Main {}", "MelodySoundPlayer.java", untouched), null, null, List.of("Look at createSound."));
        assertTrue(p.contains("  1| public class MelodySoundPlayer"), "line numbers: " + p);
        assertTrue(p.contains("UNCHANGED from the starter"), "an untouched file is flagged");
        assertTrue(p.contains("return new MelodySound(melody)"), "the reference is given to the model");
        assertFalse(p.contains("SECRET TEST CODE"), "the check code is never sent");
        assertFalse(p.contains("--- Main.java"), "the provided main is not part of what the learner fixes");
        assertTrue(p.contains("HINTS ALREADY GIVEN") && p.contains("Look at createSound."));
        String edited = HintCoach.user(ch, Map.of("MelodySoundPlayer.java", "public class MelodySoundPlayer { int x; // TODO old\\n}"), null, null, List.of());
        assertTrue(edited.contains("edited, 1 TODO comment still there"), edited);
    }

    @Test void theInstructionsForbidPraiseAndRequireDiagnosisAtEveryLevel() {
        for (int level = 1; level <= 3; level++) {
            String s = HintCoach.system(Lang.JAVA, level);
            assertTrue(s.contains("Never open with praise"), "level " + level);
            assertTrue(s.contains("Compare the learner's code"), "level " + level);
            assertTrue(s.contains("LEVEL " + level), "level " + level);
        }
        assertTrue(HintCoach.system(Lang.JAVA, 3).contains("Java"), "the fix is in the learner's language");
    }

    @Test void withoutTheAiTheHintStillStatesWhatIsActuallyWrong() {
        var compile = result(false, List.of(new Diagnostic("MelodySoundPlayer.java", 9, "error", "incompatible types")), List.of());
        assertTrue(HintCoach.fallback(1, compile, List.of()).contains("does not compile") && HintCoach.fallback(1, compile, List.of()).contains("line 9"));
        var failing = result(true, List.of(), List.of(new TestResult("Melody plays", false, "got <Sound failed>")));
        assertTrue(HintCoach.fallback(1, failing, List.of()).contains("Melody plays"));
        assertTrue(HintCoach.fallback(2, failing, List.of()).contains("got <Sound failed>"));
        assertTrue(HintCoach.fallback(1, result(true, List.of(), List.of(new TestResult("A", true, null))), List.of()).contains("submit"));
    }
}
