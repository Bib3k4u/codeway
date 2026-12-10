package com.codeway.interview;

import com.codeway.service.Json;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** The learner's per-topic comfort (for the picker and the "practise your weakest topic" suggestion) and their searchable interview history. */
@Service
public class InterviewProgressService {
    public static final int PAGE_SIZE = 12;
    public static final int MAX_PAGE_SIZE = 50;

    public record Row(Long id, long at, String topic, String topicLabel, int durationMin, int questions, Double overall, String verdict, String endReason) {}
    public record TopicRow(String id, String label, Double score, int samples, String confidence, Long updatedAt) {}
    public record Progress(List<TopicRow> topics, TopicRow weakest) {}
    public record HistoryPage(List<Row> items, int page, int size, long total, int pages) {}

    private final InterviewSessionRepo sessions;
    private final TopicScoreRepo topicScores;

    public InterviewProgressService(InterviewSessionRepo sessions, TopicScoreRepo topicScores) { this.sessions = sessions; this.topicScores = topicScores; }

    public Progress progress(Long userId) {
        Map<String, TopicScore> have = new HashMap<>();
        topicScores.findByUserId(userId).forEach(t -> have.put(t.topic, t));
        List<TopicRow> rows = new ArrayList<>();
        for (Topic t : Topic.values()) {
            TopicScore s = have.get(t.id);
            rows.add(s == null ? new TopicRow(t.id, t.label, null, 0, "none", null)
                    : new TopicRow(t.id, t.label, s.score, s.samples, ScoreCalculator.confidence(s.samples), s.updatedAt.toEpochMilli()));
        }
        // weakest = lowest score among topics actually practised; with equal scores the one with less evidence comes first
        TopicRow weakest = rows.stream().filter(r -> r.score() != null).min(Comparator.comparingDouble(TopicRow::score).thenComparingInt(TopicRow::samples)).orElse(null);
        return new Progress(rows, weakest);
    }

    /**
     * Finished interviews, newest first, one page at a time. {@code q} matches the topic name or the verdict; {@code topic} is a topic id or "mixed";
     * {@code verdict} is one of the report verdicts; {@code days} limits to the last N days (0 = all time).
     */
    public HistoryPage history(Long userId, int page, int size, String q, String topic, String verdict, int days) {
        int pageNo = Math.max(0, page), pageSize = size <= 0 ? PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        Specification<InterviewSession> spec = (root, query, cb) -> {
            List<jakarta.persistence.criteria.Predicate> all = new ArrayList<>();
            all.add(cb.equal(root.get("userId"), userId));
            all.add(cb.equal(root.get("status"), InterviewSession.COMPLETED));
            if (topic != null && !topic.isBlank()) all.add("mixed".equals(topic) ? cb.isNull(root.get("topic")) : cb.equal(root.get("topic"), topic));
            if (verdict != null && !verdict.isBlank()) all.add(cb.equal(root.get("verdict"), verdict));
            if (days > 0) all.add(cb.greaterThanOrEqualTo(root.<Instant>get("createdAt"), Instant.now().minus(Duration.ofDays(days))));
            if (q != null && !q.isBlank()) {
                String needle = q.strip().toLowerCase(Locale.ROOT);
                List<jakarta.persistence.criteria.Predicate> any = new ArrayList<>();
                List<String> ids = Arrays.stream(Topic.values()).filter(t -> t.label.toLowerCase(Locale.ROOT).contains(needle) || t.id.contains(needle)).map(t -> t.id).toList();
                if (!ids.isEmpty()) any.add(root.get("topic").in(ids));
                if ("mixed topics".contains(needle) || "mixed".contains(needle)) any.add(cb.isNull(root.get("topic")));
                any.add(cb.like(cb.lower(root.get("verdict")), "%" + needle.replace("%", "").replace("_", "") + "%"));
                all.add(cb.or(any.toArray(new jakarta.persistence.criteria.Predicate[0])));
            }
            return cb.and(all.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        Page<InterviewSession> found = sessions.findAll(spec, PageRequest.of(pageNo, pageSize, Sort.by(Sort.Direction.DESC, "createdAt")));
        List<Row> items = found.getContent().stream().map(s -> new Row(s.id, s.createdAt.toEpochMilli(), s.topic, s.topic == null ? "Mixed topics" : InterviewService.label(s.topic),
                s.durationMin, Json.list(s.planJson).size(), s.overallScore, s.verdict, s.endReason)).toList();
        return new HistoryPage(items, pageNo, pageSize, found.getTotalElements(), found.getTotalPages());
    }
}
