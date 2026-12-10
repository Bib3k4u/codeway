package com.codeway.interview;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

/**
 * Sam's voice, made on the server with Piper (a small offline text to speech program), so every learner hears the same male voice whatever
 * their browser or computer offers. The sound is made in memory and sent straight back: nothing is written to disk and nothing is kept.
 *
 * To keep it cheap on a small machine: at most {@code concurrency} voices are made at once (others wait a few seconds, then are told to
 * try again), one line is cut at {@code maxChars}, and each interview can ask for only {@code perInterviewChars} characters in total.
 * The audio is squeezed to MP3 with {@code lame} when it is installed (about 4 KB for each second of speech, a tenth of raw sound), else
 * sent as WAV. Not configured (no program or voice file) means every call answers 501 and the browser's own voice is used instead.
 */
@Service
public class InterviewVoice {
    public record Audio(byte[] bytes, String contentType) {}

    private static final ObjectMapper JSON = new ObjectMapper();
    private final String bin, model, encoder;
    private final int maxChars, perInterviewChars, timeoutSec;
    /** How slowly Sam talks (1 is Piper's normal pace, higher is slower) and the quiet after each sentence, in seconds. */
    private final double lengthScale, sentenceSilence;
    private final Semaphore slots;
    private final ExecutorService io = Executors.newVirtualThreadPerTaskExecutor();
    /** Characters spoken so far per interview; only the most recent interviews are remembered. */
    private final Map<Long, Integer> spent = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Integer> e) { return size() > 500; }
    };
    private volatile Integer sampleRate;

    public InterviewVoice(@Value("${codeway.interview.voice.bin:}") String bin, @Value("${codeway.interview.voice.model:}") String model,
                          @Value("${codeway.interview.voice.encoder:}") String encoder, @Value("${codeway.interview.voice.max-chars:700}") int maxChars,
                          @Value("${codeway.interview.voice.per-interview-chars:20000}") int perInterviewChars,
                          @Value("${codeway.interview.voice.concurrency:2}") int concurrency, @Value("${codeway.interview.voice.timeout-seconds:25}") int timeoutSec,
                          @Value("${codeway.interview.voice.length-scale:1.15}") double lengthScale,
                          @Value("${codeway.interview.voice.sentence-silence:0.5}") double sentenceSilence) {
        this.bin = bin.trim(); this.model = model.trim(); this.encoder = encoder.trim();
        this.lengthScale = Math.min(2.0, Math.max(0.7, lengthScale)); this.sentenceSilence = Math.min(2.0, Math.max(0.0, sentenceSilence));
        this.maxChars = maxChars; this.perInterviewChars = perInterviewChars; this.timeoutSec = timeoutSec;
        this.slots = new Semaphore(Math.max(1, concurrency));
    }

    public boolean available() { return !bin.isEmpty() && !model.isEmpty() && new File(bin).canExecute() && new File(model).isFile(); }

    /** The line to speak: markdown marks removed, one line, cut at a sentence end when it is longer than the limit. */
    String clean(String text) {
        String t = text == null ? "" : text.replaceAll("```[\\s\\S]*?```", " ").replaceAll("[`*_#>]", "").replaceAll("\\s+", " ").trim();
        if (t.length() <= maxChars) return t;
        String cut = t.substring(0, maxChars);
        int end = Math.max(cut.lastIndexOf(". "), Math.max(cut.lastIndexOf("? "), cut.lastIndexOf("! ")));
        return end > maxChars / 2 ? cut.substring(0, end + 1) : cut;
    }

    /** Makes the speech for one line of interview `interviewId`. Throws 501 (not set up), 429 (this interview's allowance used) or 503 (busy / failed). */
    public Audio speak(Long interviewId, String text) {
        if (!available()) throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "Server voice is not set up.");
        String line = clean(text);
        if (line.isEmpty()) throw new ResponseStatusException(HttpStatus.NO_CONTENT, "Nothing to say.");
        synchronized (spent) {
            int used = spent.getOrDefault(interviewId, 0);
            if (used + line.length() > perInterviewChars) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Voice allowance for this interview is used.");
            spent.put(interviewId, used + line.length());
        }
        boolean got = false;
        try {
            got = slots.tryAcquire(4, TimeUnit.SECONDS);
            if (!got) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The voice is busy. Try again in a moment.");
            return synthesize(line);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Interrupted.");
        } finally {
            if (got) slots.release();
        }
    }

    private Audio synthesize(String line) {
        int rate = sampleRate();
        List<Process> procs = null;
        try {
            ProcessBuilder piper = new ProcessBuilder(bin, "--model", model, "--output-raw",
                    "--length-scale", String.format(java.util.Locale.ROOT, "%.2f", lengthScale), "--sentence-silence", String.format(java.util.Locale.ROOT, "%.2f", sentenceSilence))
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            boolean mp3 = !encoder.isEmpty() && new File(encoder).canExecute();
            List<ProcessBuilder> chain = mp3
                    ? List.of(piper, new ProcessBuilder(encoder, "-r", "-s", String.valueOf(rate / 1000.0), "--bitwidth", "16", "--signed", "--little-endian", "-m", "m", "-b", "32", "--quiet", "-", "-")
                            .redirectError(ProcessBuilder.Redirect.DISCARD))
                    : List.of(piper);
            procs = ProcessBuilder.startPipeline(chain);
            Process first = procs.get(0), last = procs.get(procs.size() - 1);
            try (var in = first.getOutputStream()) { in.write(line.getBytes(StandardCharsets.UTF_8)); in.write('\n'); }
            Future<byte[]> out = io.submit(() -> last.getInputStream().readAllBytes());
            byte[] bytes;
            try { bytes = out.get(timeoutSec, TimeUnit.SECONDS); }
            catch (TimeoutException e) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The voice took too long."); }
            if (bytes.length == 0) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The voice made no sound.");
            return mp3 ? new Audio(bytes, "audio/mpeg") : new Audio(wav(bytes, rate), "audio/wav");
        } catch (ResponseStatusException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Interrupted.");
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The voice failed.");
        } finally {
            if (procs != null) for (Process p : procs) p.destroyForcibly();    // a finished process ignores this; a stuck one is ended
        }
    }

    /** The voice's sample rate, from the .json that sits next to the .onnx file (22050 for the medium voices). */
    private int sampleRate() {
        Integer known = sampleRate;
        if (known != null) return known;
        int rate = 22050;
        try {
            File cfg = new File(model + ".json");
            if (cfg.isFile()) {
                JsonNode n = JSON.readTree(cfg).path("audio").path("sample_rate");
                if (n.canConvertToInt() && n.asInt() >= 8000) rate = n.asInt();
            }
        } catch (IOException ignored) { /* the default is right for the medium voices */ }
        sampleRate = rate;
        return rate;
    }

    /** Raw 16-bit mono sound with a WAV header in front, so a browser can play it. */
    static byte[] wav(byte[] pcm, int rate) {
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + pcm.length).put("WAVE".getBytes(StandardCharsets.US_ASCII));
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcm.length).put(pcm);
        return b.array();
    }
}
