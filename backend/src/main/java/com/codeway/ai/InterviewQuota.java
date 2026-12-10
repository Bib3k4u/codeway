package com.codeway.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Daily AI allowance of the mock-interview room (UTC days), kept apart from {@link AiQuota} so a long interview never uses up the
 * calls a learner needs for hints and exercises, and the other way round. Per learner and for the whole app.
 */
@Component
public class InterviewQuota extends AiQuota {
    public InterviewQuota(@Value("${codeway.interview.ai-user-limit:80}") int perUser,
                          @Value("${codeway.interview.ai-global-limit:600}") int global) {
        super(perUser, global);
    }
}
