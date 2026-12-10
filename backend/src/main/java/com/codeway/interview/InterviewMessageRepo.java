package com.codeway.interview;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface InterviewMessageRepo extends JpaRepository<InterviewMessage, Long> {
    List<InterviewMessage> findBySessionIdOrderById(Long sessionId);
}
