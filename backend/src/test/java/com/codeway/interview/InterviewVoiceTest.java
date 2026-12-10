package com.codeway.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class InterviewVoiceTest {
    @TempDir Path dir;
    private Path fakePiper, model;

    @BeforeEach void setUp() throws Exception {
        assumeTrue(!System.getProperty("os.name").toLowerCase().contains("win"));
        // A stand-in for Piper: reads the text, writes 1000 bytes of "sound" to stdout and records what it was asked to say
        fakePiper = dir.resolve("piper");
        Files.writeString(fakePiper, "#!/bin/sh\necho \"$@\" > \"" + dir.resolve("args.txt") + "\"\ncat > \"" + dir.resolve("said.txt") + "\"\nhead -c 1000 /dev/zero\n");
        Files.setPosixFilePermissions(fakePiper, PosixFilePermissions.fromString("rwxr-xr-x"));
        model = dir.resolve("voice.onnx");
        Files.writeString(model, "x");
        Files.writeString(dir.resolve("voice.onnx.json"), "{\"audio\":{\"sample_rate\":16000}}");
    }

    private InterviewVoice voice(String bin, String file, int perInterview) {
        return new InterviewVoice(bin, file, "", 60, perInterview, 2, 10, 1.15, 0.5);
    }

    @Test void notSetUpAnswersNotImplemented() {
        assertThat(voice("", "", 1000).available()).isFalse();
        assertThatThrownBy(() -> voice("", "", 1000).speak(1L, "Hello"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(501));
        assertThat(voice("/nope/piper", model.toString(), 1000).available()).isFalse();
    }

    @Test void speaksInMemoryAsWavAtTheVoicesSampleRate() throws Exception {
        var v = voice(fakePiper.toString(), model.toString(), 1000);
        assertThat(v.available()).isTrue();
        var audio = v.speak(1L, "Hello, **walk me through** your `plan`.");
        assertThat(audio.contentType()).isEqualTo("audio/wav");
        assertThat(audio.bytes()).hasSize(44 + 1000);
        assertThat(new String(audio.bytes(), 0, 4, StandardCharsets.US_ASCII)).isEqualTo("RIFF");
        assertThat(java.nio.ByteBuffer.wrap(audio.bytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(24)).isEqualTo(16000);   // sample rate from the .json
        assertThat(Files.readString(dir.resolve("said.txt")).trim()).isEqualTo("Hello, walk me through your plan.");              // markdown marks removed
        try (var files = Files.list(dir)) {                                                                                           // nothing but the test's own files was written
            assertThat(files.map(p -> p.getFileName().toString()).toList()).containsExactlyInAnyOrder("piper", "voice.onnx", "voice.onnx.json", "said.txt", "args.txt");
        }
    }

    @Test void sam_talksSlowerAndPausesAfterEachSentence() throws Exception {
        voice(fakePiper.toString(), model.toString(), 1000).speak(1L, "One. Two.");
        assertThat(Files.readString(dir.resolve("args.txt"))).contains("--output-raw").contains("--length-scale 1.15").contains("--sentence-silence 0.50");
    }

    @Test void longLinesAreCutAtASentenceAndCodeBlocksAreSkipped() {
        var v = voice(fakePiper.toString(), model.toString(), 1000);
        assertThat(v.clean("Here is code:\n```java\nint x = 1;\n```\nWhat is its complexity?")).isEqualTo("Here is code: What is its complexity?");
        String text = "This first sentence is long enough to count. Then the second sentence keeps going on and on until it is far too long.";
        assertThat(v.clean(text)).isEqualTo("This first sentence is long enough to count.");
    }

    @Test void eachInterviewHasACharacterAllowance() {
        var v = voice(fakePiper.toString(), model.toString(), 40);
        v.speak(7L, "Twenty characters....");   // 21
        assertThatThrownBy(() -> v.speak(7L, "Another twenty characters"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(429));
        assertThat(v.speak(8L, "Short line").bytes()).isNotEmpty();
    }

    @Test void aProgramThatMakesNoSoundIsAnErrorNotEmptyAudio() throws Exception {
        Path silent = dir.resolve("silent");
        Files.writeString(silent, "#!/bin/sh\ncat > /dev/null\n");
        Files.setPosixFilePermissions(silent, PosixFilePermissions.fromString("rwxr-xr-x"));
        assertThatThrownBy(() -> voice(silent.toString(), model.toString(), 1000).speak(1L, "Hello"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
    }

    /** Against the real Piper and lame, when PIPER_TEST_BIN / PIPER_TEST_MODEL / PIPER_TEST_LAME are set (not in CI). */
    @Test void realPiperMakesAnMp3() {
        String bin = System.getenv("PIPER_TEST_BIN"), mdl = System.getenv("PIPER_TEST_MODEL"), lame = System.getenv("PIPER_TEST_LAME");
        assumeTrue(bin != null && mdl != null && lame != null && new File(bin).canExecute());
        var v = new InterviewVoice(bin, mdl, lame, 700, 20000, 2, 25, 1.15, 0.5);
        var audio = v.speak(1L, "Hi, I am Sam. Walk me through your plan before you start coding.");
        assertThat(audio.contentType()).isEqualTo("audio/mpeg");
        assertThat(audio.bytes().length).isBetween(5_000, 40_000);
        assertThat(audio.bytes()[0] & 0xFF).isIn(0xFF, 0x49);   // MP3 frame sync or an ID3 tag
    }
}
