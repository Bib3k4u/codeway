package com.codeway.interview;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface InterviewProblemRepo extends JpaRepository<InterviewProblem, Long> {
    List<InterviewProblem> findByTopicAndDifficultyAndValidatedTrue(String topic, int difficulty);
    List<InterviewProblem> findByTopicAndValidatedTrue(String topic);
    long countByValidatedTrue();
}
