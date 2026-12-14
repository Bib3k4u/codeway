package com.codeway.interview;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface InterviewNoteRepo extends JpaRepository<InterviewNote, Long> {
    List<InterviewNote> findByQuestionIdOrderById(Long questionId);
    List<InterviewNote> findBySessionIdOrderById(Long sessionId);
    long countByQuestionIdAndParentIdIsNull(Long questionId);
    long countByQuestionIdAndParentIdIsNotNull(Long questionId);
    void deleteByParentId(Long parentId);
}
