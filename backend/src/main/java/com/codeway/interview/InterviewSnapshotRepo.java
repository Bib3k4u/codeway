package com.codeway.interview;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface InterviewSnapshotRepo extends JpaRepository<InterviewSnapshot, Long> {
    Optional<InterviewSnapshot> findFirstByQuestionIdOrderByIdDesc(Long questionId);
    List<InterviewSnapshot> findByQuestionIdOrderById(Long questionId);
}
