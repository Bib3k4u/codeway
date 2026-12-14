package com.codeway.interview;

import com.codeway.ai.AiClient;
import com.codeway.ai.InterviewQuota;
import com.codeway.service.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import java.util.*;

/** The AI interviewer: turns the stored conversation plus the live code into the next thing a real interviewer would say. */
@Service
public class InterviewerService {
    static final int MAX_AI_CALLS_PER_INTERVIEW = 70;
    private static final int HISTORY_MESSAGES = 30;
    static final int MAX_NOTE_ACTIONS = 2;

    /** @param hint whether this reply gave a hint (counted against the candidate); @param stage where the conversation is */
    public record Reply(String text, boolean hint, String stage, boolean fromModel, List<NoteAction> notes) {
        public Reply(String text, boolean hint, String stage, boolean fromModel) { this(text, hint, stage, fromModel, List.of()); }
    }

    /** Something the interviewer wants done on the notes pad: add a block, reply in a block's thread, or rewrite one of its own blocks. */
    public record NoteAction(String op, Long block, String kind, String text, String status) {}

    private final AiClient ai;
    private final InterviewQuota quota;

    public InterviewerService(AiClient ai, InterviewQuota quota) { this.ai = ai; this.quota = quota; }

    public boolean available() { return ai.isConfigured(); }

    Reply reply(InterviewSession s, InterviewProblem p, InterviewQuestion q, List<InterviewMessage> transcript, String candidateSays, boolean spoken,
                Map<String, String> files, long secondsLeft, int questionCount, List<InterviewerPrompts.Overview> overview, List<InterviewNote> notes) {
        if (!ai.isConfigured() || s.aiCalls >= MAX_AI_CALLS_PER_INTERVIEW)
            return new Reply(s.aiCalls >= MAX_AI_CALLS_PER_INTERVIEW
                    ? "We've covered a lot already, so I'll let you work on it now. Keep talking me through your thinking in your head, and run your code when you're ready."
                    : "I can't reply right now. Keep working, and run your code when you're ready.", false, "coding", false);
        List<AiClient.Msg> history = new ArrayList<>();
        // the earlier turns as plain text; the latest turn carries the live code and results
        List<InterviewMessage> recent = transcript.size() > HISTORY_MESSAGES ? transcript.subList(transcript.size() - HISTORY_MESSAGES, transcript.size()) : transcript;
        Map<Long, InterviewerPrompts.Overview> byQuestion = new HashMap<>();
        overview.forEach(o -> byQuestion.put(o.questionId(), o));
        for (InterviewMessage m : recent) {
            boolean mine = Objects.equals(m.questionId, q.id), event = InterviewMessage.EVENT.equals(m.role);
            if (event && !mine && !"switch".equals(m.kind)) continue;          // another problem's run and submit notes are not this conversation
            var other = mine ? null : byQuestion.get(m.questionId);
            String tag = other == null ? "" : "(Problem " + other.number() + ": " + other.title() + ") ";
            String role = InterviewMessage.INTERVIEWER.equals(m.role) ? "assistant" : "user";
            String text = (event ? "[note] " : "") + tag + m.content;
            if (!history.isEmpty() && history.get(history.size() - 1).role().equals(role) && "assistant".equals(role)) {
                AiClient.Msg last = history.remove(history.size() - 1);
                history.add(new AiClient.Msg(role, last.content() + "\n" + text));
            } else history.add(new AiClient.Msg(role, text));
        }
        long onQuestion = q.spent(java.time.Instant.now());
        String label = (q.idx + 1) + " of " + questionCount + " - " + p.title;
        history.add(new AiClient.Msg("user", InterviewerPrompts.turn(label, candidateSays, spoken, secondsLeft, onQuestion, files,
                q.lastRunJson == null ? null : runLine(q.lastRunJson), q.lastSubmitJson == null ? null : submitLine(q.lastSubmitJson), q.hintsUsed, notes)));
        try {
            String raw = ai.converse(quota, ai.hintModel(), InterviewerPrompts.system(p, s.durationMin, q.idx + 1, questionCount, q.hintsUsed, overview), history, true);
            s.aiCalls++;
            return parse(raw, q.hintsUsed < InterviewerPrompts.MAX_HINTS);
        } catch (AiClient.QuotaExceeded e) {
            return new Reply("I've run out of questions I can ask for today, so I'll leave you to it. Keep going on your own, and run your code to check it.", false, "coding", false);
        } catch (Exception e) {
            System.err.println("[interview] interviewer reply failed: " + e.getMessage());
            return new Reply("Sorry, I lost my train of thought. Could you say that again?", false, "coding", false);
        }
    }

    static Reply parse(String raw, boolean hintsLeft) {
        try {
            JsonNode n = Json.M.readTree(raw);
            String text = n.path("reply").asText("").strip();
            if (text.isEmpty()) throw new IllegalStateException("empty reply");
            return new Reply(text, hintsLeft && n.path("hint").asBoolean(false), n.path("stage").asText("coding"), true, actions(n.path("notes")));
        } catch (Exception e) {
            String text = raw == null ? "" : raw.strip();
            return new Reply(text.isEmpty() ? "Could you say that again?" : text, false, "coding", true);
        }
    }

    /** The pad actions in a reply: only well-formed ones, at most {@link #MAX_NOTE_ACTIONS}; what each may touch is checked again when it is applied. */
    static List<NoteAction> actions(JsonNode n) {
        List<NoteAction> out = new ArrayList<>();
        if (!n.isArray()) return out;
        for (JsonNode a : n) {
            if (out.size() >= MAX_NOTE_ACTIONS) break;
            String op = a.path("op").asText(""), text = a.path("text").asText("").strip();
            if (text.isEmpty() || !List.of("add", "reply", "revise").contains(op)) continue;
            Long block = a.path("block").canConvertToLong() && a.path("block").asLong() > 0 ? a.path("block").asLong() : null;
            if (!op.equals("add") && block == null) continue;
            String kind = "dryrun".equals(a.path("kind").asText()) ? InterviewNote.DRYRUN : InterviewNote.NOTE;
            String status = a.path("status").asText("");
            out.add(new NoteAction(op, block, kind, text, List.of("checked", "retry").contains(status) ? status : null));
        }
        return out;
    }

    private static String runLine(String json) {
        JsonNode n = Json.M.valueToTree(Json.any(json));
        if (!n.path("compiled").asBoolean(true)) return "did not compile: " + n.path("diagnostics").toString();
        return n.path("passed").asInt() + " of " + n.path("total").asInt() + " passed"
                + (n.path("timedOut").asBoolean() ? ", timed out" : "") + ", failing: " + n.path("failed").toString();
    }

    private static String submitLine(String json) {
        JsonNode n = Json.M.valueToTree(Json.any(json));
        if (!n.path("compiled").asBoolean(true)) return "did not compile";
        return n.path("passed").asInt() + " of " + n.path("total").asInt() + " passed"
                + (n.path("timedOut").asBoolean() ? ", timed out" : "") + ", failing hidden tests (private, never name them): " + n.path("failed").toString();
    }
}
