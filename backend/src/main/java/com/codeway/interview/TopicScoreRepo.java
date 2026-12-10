package com.codeway.interview;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface TopicScoreRepo extends JpaRepository<TopicScore, Long> {
    List<TopicScore> findByUserId(Long userId);
    Optional<TopicScore> findByUserIdAndTopic(Long userId, String topic);
}
