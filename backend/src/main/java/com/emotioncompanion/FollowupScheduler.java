package com.emotioncompanion;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "companion.followup.scheduler-enabled", havingValue = "true", matchIfMissing = true)
class FollowupScheduler {
    private static final Logger log = LoggerFactory.getLogger(FollowupScheduler.class);
    private final FollowupStore store;
    private final AgentClient agent;

    FollowupScheduler(FollowupStore store, AgentClient agent) {
        this.store = store;
        this.agent = agent;
    }

    @Scheduled(fixedDelayString = "${companion.followup.scan-delay:5s}")
    void scan() {
        for (var candidate : store.due(Instant.now())) {
            if (Thread.currentThread().isInterrupted()) return;
            var claim = store.claim(candidate, Instant.now());
            if (claim == null) continue;

            String text;
            try {
                text = agent.generateFollowup(claim.input());
            } catch (ApiException error) {
                log.warn("followup_generation_failed agreement={} attempt={} code={}",
                        candidate.id(), claim.attempts(), error.code);
                store.retry(claim, Instant.now());
                continue;
            }
            if (store.deliver(claim, text, Instant.now())) log.info("followup_delivered agreement={}", candidate.id());
        }
    }
}
