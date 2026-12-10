package com.codeway.interview;

import jakarta.persistence.*;
import java.time.Instant;

/** How comfortable a learner is with one interview topic, from their interviews: a recency-weighted score and how many questions it rests on. */
@Entity @Table(name = "interview_topic_scores", uniqueConstraints = @UniqueConstraint(name = "uq_interview_topic_user", columnNames = {"userId", "topic"}))
public class TopicScore {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long userId;
    public String topic;
    public double score;                 // 0..100
    public int samples;                  // questions the score is based on
    public Instant updatedAt = Instant.now();
}
