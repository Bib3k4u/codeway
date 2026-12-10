package com.codeway.interview;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.*;

/**
 * Keeps a few ready problems per topic and difficulty, so starting an interview is instant instead of a minute of writing. One problem is
 * started at a time, only while the interview AI allowance has room, and nothing is made for a kind that already has enough stored.
 */
@Component
@ConditionalOnProperty(name = "codeway.interview.warm", havingValue = "true")
public class InterviewBankWarmer {
    private final InterviewProblemService problems;
    private final int target;

    public InterviewBankWarmer(InterviewProblemService problems, @Value("${codeway.interview.warm-target:2}") int target) {
        this.problems = problems; this.target = target;
    }

    @Scheduled(initialDelayString = "${codeway.interview.warm-delay-ms:180000}", fixedDelayString = "${codeway.interview.warm-every-ms:120000}")
    void tick() {
        if (!problems.idle()) return;
        List<Topic> topics = new ArrayList<>(Arrays.asList(Topic.values()));
        Collections.shuffle(topics);
        for (int difficulty : new int[]{2, 1, 3})
            for (Topic t : topics)
                if (problems.bank(t, difficulty).size() < target) { problems.warm(t, difficulty); return; }
    }
}
