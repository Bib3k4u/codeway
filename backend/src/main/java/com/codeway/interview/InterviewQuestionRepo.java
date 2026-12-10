package com.codeway.interview;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface InterviewQuestionRepo extends JpaRepository<InterviewQuestion, Long> {
    List<InterviewQuestion> findBySessionIdOrderByIdx(Long sessionId);
    List<InterviewQuestion> findByUserId(Long userId);
}
