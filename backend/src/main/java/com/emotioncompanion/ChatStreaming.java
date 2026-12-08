package com.emotioncompanion;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
class ChatStreaming {
    private static final Logger log = LoggerFactory.getLogger(ChatStreaming.class);
    private final ChatStore store;
    private final AgentClient agent;
    private final ThreadPoolExecutor executor;

    ChatStreaming(ChatStore store, AgentClient agent, ThreadPoolExecutor executor,
                  io.micrometer.core.instrument.MeterRegistry metrics) {
        metrics.gauge("companion.chat.workers.active", executor, ThreadPoolExecutor::getActiveCount);
        this.store = store;
        this.agent = agent;
        this.executor = executor;
    }

    SseEmitter start(String conversation, String owner, Domain.Send message) {
        var emitter = new SseEmitter(60_000L);
        var committed = new CompletableFuture<Domain.BeginTurn>();
        String traceId = org.slf4j.MDC.get("traceId");
        var worker = new FutureTask<Void>(() -> {
            Domain.BeginTurn turn = committed.get();
            try (var ignored = org.slf4j.MDC.putCloseable("traceId", traceId)) {
                send(turn, emitter);
                return null;
            }
        });
        try {
            executor.execute(worker);
        } catch (RejectedExecutionException busy) {
            throw new ApiException(503, "agent_busy");
        }
        // Only the request thread opens the short acceptance transaction. The worker
        // cannot call the model until that transaction has returned successfully.
        Domain.BeginTurn turn;
        try {
            turn = store.begin(conversation, owner, message);
        } catch (RuntimeException | Error failed) {
            worker.cancel(true);
            executor.remove(worker);
            throw failed;
        }
        Runnable cancel = () -> {
            if (worker.cancel(true)) {
                executor.remove(worker);
                markFailed(turn.id());
            }
        };
        emitter.onTimeout(cancel);
        emitter.onError(error -> cancel.run());
        committed.complete(turn);
        return emitter;
    }

    void send(Domain.BeginTurn turn, SseEmitter emitter) {
        try {
            emitter.send(SseEmitter.event().name("accepted").data(Map.of("turnId", turn.id())));
            Domain.AgentReply reply = agent.stream(turn.input(), text ->
                    emitter.send(SseEmitter.event().name("delta").data(Map.of("text", text))));
            if (!store.complete(turn.id(), reply)) {
                throw new ApiException(504, "turn_expired");
            }
            emitter.send(SseEmitter.event().name("done").data(Map.of("turnId", turn.id(), "reply", reply)));
            emitter.complete();
        } catch (Exception error) {
            Thread.interrupted();
            markFailed(turn.id());
            String code = error instanceof ApiException apiError ? apiError.code
                    : error instanceof HttpTimeoutException ? "agent_timeout" : "stream_failed";
            log.warn("chat_stream_ended turn={} code={}", turn.id(), code);
            try {
                emitter.send(SseEmitter.event().name("error").data(Map.of("turnId", turn.id(), "code", code)));
                emitter.complete();
            } catch (IOException | IllegalStateException disconnected) {
                emitter.completeWithError(disconnected);
            }
        }
    }

    private void markFailed(String id) {
        try {
            store.fail(id);
        } catch (RuntimeException error) {
            log.warn("cannot_mark_turn_failed turn={} type={}", id, error.getClass().getSimpleName());
        }
    }
}

@Configuration(proxyBeanMethods = false)
class ChatExecutorConfiguration {
    @Bean(destroyMethod = "shutdownNow")
    ThreadPoolExecutor chatExecutor() {
        return new ThreadPoolExecutor(8, 8, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8),
                Thread.ofPlatform().name("chat-stream-", 1).factory(), new ThreadPoolExecutor.AbortPolicy());
    }
}
