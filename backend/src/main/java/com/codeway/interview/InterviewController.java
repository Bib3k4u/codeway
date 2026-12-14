package com.codeway.interview;

import com.codeway.auth.AuthInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

/** Mock interviews. Every call is for the signed-in learner's own interview; the service answers 404 for anyone else's. */
@RestController
@RequestMapping("/api/interviews")
public class InterviewController {
    public record StartReq(String mode, String topic, Integer minutes) {}
    public record CodeReq(Map<String, String> files) {}
    public record CustomReq(Map<String, String> files, String code) {}
    public record SwitchReq(Integer index, Map<String, String> files) {}
    public record NoteReq(String text, String kind, Long parentId) {}
    public record MessageReq(String text, Boolean spoken, Map<String, String> files) {}

    private final InterviewService interviews;
    private final InterviewProgressService progress;
    private final InterviewVoice voice;

    public InterviewController(InterviewService interviews, InterviewProgressService progress, InterviewVoice voice) {
        this.interviews = interviews; this.progress = progress; this.voice = voice;
    }

    private static Long uid(HttpServletRequest r) { return (Long) r.getAttribute(AuthInterceptor.ATTR); }

    @GetMapping("/catalog")
    public InterviewViews.Catalog catalog(HttpServletRequest req) { return interviews.catalog(uid(req)); }

    /** Topic comfort scores, the weakest topic, and past interviews. */
    @GetMapping("/progress")
    public InterviewProgressService.Progress progress(HttpServletRequest req) { return progress.progress(uid(req)); }

    /** Past interviews: searchable, filterable and paged (12 a page). */
    @GetMapping("/history")
    public InterviewProgressService.HistoryPage history(HttpServletRequest req, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "12") int size,
                                                        @RequestParam(required = false) String q, @RequestParam(required = false) String topic,
                                                        @RequestParam(required = false) String verdict, @RequestParam(defaultValue = "0") int days) {
        return progress.history(uid(req), page, size, q, topic, verdict, days);
    }

    /** Starts an interview (or returns the one under way). Status PREPARING means the first problem is still being written: poll GET until ACTIVE. */
    @PostMapping
    public InterviewViews.Session start(HttpServletRequest req, @RequestBody StartReq body) {
        InterviewSession s = interviews.start(uid(req), body.mode(), body.topic(), body.minutes() == null ? 0 : body.minutes());
        return interviews.view(uid(req), s.id);
    }

    @GetMapping("/{id}")
    public InterviewViews.Session get(HttpServletRequest req, @PathVariable Long id) { return interviews.view(uid(req), id); }

    @PutMapping("/{id}/code")
    public void saveCode(HttpServletRequest req, @PathVariable Long id, @RequestBody CodeReq body) { interviews.saveCode(uid(req), id, body.files()); }

    @PostMapping("/{id}/run")
    public Map<String, Object> run(HttpServletRequest req, @PathVariable Long id, @RequestBody CodeReq body) { return interviews.run(uid(req), id, body.files()); }

    @PostMapping("/{id}/custom")
    public Map<String, Object> custom(HttpServletRequest req, @PathVariable Long id, @RequestBody CustomReq body) { return interviews.custom(uid(req), id, body.files(), body.code()); }

    @PostMapping("/{id}/submit")
    public Map<String, Object> submit(HttpServletRequest req, @PathVariable Long id, @RequestBody CodeReq body) { return interviews.submit(uid(req), id, body.files()); }

    @PostMapping("/{id}/messages")
    public InterviewViews.Session message(HttpServletRequest req, @PathVariable Long id, @RequestBody MessageReq body) {
        return interviews.message(uid(req), id, body.text(), Boolean.TRUE.equals(body.spoken()), body.files());
    }

    /** Sam's voice for one of his lines, made on the server and never stored. 501 when the server has no voice set up (the browser's voice is used then). */
    @PostMapping("/{id}/messages/{messageId}/speech")
    public org.springframework.http.ResponseEntity<byte[]> speech(HttpServletRequest req, @PathVariable Long id, @PathVariable Long messageId) {
        var audio = voice.speak(id, interviews.interviewerLine(uid(req), id, messageId));
        return org.springframework.http.ResponseEntity.ok().contentType(org.springframework.http.MediaType.parseMediaType(audio.contentType()))
                .header("Cache-Control", "no-store").body(audio.bytes());
    }

    /** The shared notes pad of the question the candidate is on. Each call answers with the whole pad. */
    @PostMapping("/{id}/notes")
    public java.util.List<InterviewViews.Note> addNote(HttpServletRequest req, @PathVariable Long id, @RequestBody NoteReq body) { return interviews.addNote(uid(req), id, body.text(), body.kind(), body.parentId()); }

    @PutMapping("/{id}/notes/{noteId}")
    public java.util.List<InterviewViews.Note> editNote(HttpServletRequest req, @PathVariable Long id, @PathVariable Long noteId, @RequestBody NoteReq body) { return interviews.editNote(uid(req), id, noteId, body.text()); }

    @DeleteMapping("/{id}/notes/{noteId}")
    public java.util.List<InterviewViews.Note> deleteNote(HttpServletRequest req, @PathVariable Long id, @PathVariable Long noteId) { return interviews.deleteNote(uid(req), id, noteId); }

    @PostMapping("/{id}/next")
    public InterviewViews.Session next(HttpServletRequest req, @PathVariable Long id) { return interviews.next(uid(req), id); }

    @PostMapping("/{id}/switch")
    public InterviewViews.Session switchTo(HttpServletRequest req, @PathVariable Long id, @RequestBody SwitchReq body) {
        return interviews.switchTo(uid(req), id, body.index() == null ? -1 : body.index(), body.files());
    }

    @PostMapping("/{id}/end")
    public InterviewViews.Session end(HttpServletRequest req, @PathVariable Long id) { return interviews.end(uid(req), id); }
}
