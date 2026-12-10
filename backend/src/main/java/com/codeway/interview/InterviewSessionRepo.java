package com.codeway.interview;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface InterviewSessionRepo extends JpaRepository<InterviewSession, Long>, JpaSpecificationExecutor<InterviewSession> {
    /** An interview that is still being prepared or running: a learner has at most one. */
    Optional<InterviewSession> findFirstByUserIdAndStatusInOrderByCreatedAtDesc(Long userId, List<String> statuses);
    long countByUserIdAndCreatedAtGreaterThanEqualAndStatusNot(Long userId, Instant since, String status);
    List<InterviewSession> findByUserIdAndStatusOrderByCreatedAtDesc(Long userId, String status);
}
