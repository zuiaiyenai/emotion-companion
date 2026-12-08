package com.emotioncompanion;

import static com.emotioncompanion.Domain.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class ChatStreamingTest {
    private final ChatStore store = mock(ChatStore.class);
    private final AgentClient agent = mock(AgentClient.class);
    private final ChatStreaming streaming = new ChatStreaming(store, agent, mock(ThreadPoolExecutor.class), new SimpleMeterRegistry());
    private final BeginTurn turn = new BeginTurn("turn", new AgentInput("你好", List.of(), List.of()));
    private final AgentReply reply = new AgentReply("在听", "listen", List.of());
    private final List<String> events = new ArrayList<>();
    private final SseEmitter emitter = new SseEmitter() {
        @Override public void send(SseEventBuilder event) {
            for (var part : event.build()) {
                if (part.getData() instanceof String line && line.startsWith("event:")) {
                    events.add(line.lines().findFirst().orElseThrow().substring(6));
                }
            }
        }
    };

    private void stubAgent() throws Exception {
        when(agent.stream(eq(turn.input()), any())).thenAnswer(call -> {
            call.<AgentClient.DeltaSink>getArgument(1).accept(reply.text());
            return reply;
        });
    }

    @Test
    void doneFollowsSuccessfulCompletionTransaction() throws Exception {
        stubAgent();
        when(store.complete(turn.id(), reply)).thenAnswer(call -> { events.add("commit"); return true; });
        streaming.send(turn, emitter);
        assertEquals(List.of("accepted", "delta", "commit", "done"), events);
        verify(store, never()).fail(any());
    }

    @Test
    void persistenceFailureEmitsErrorAndMarksTurnFailed() throws Exception {
        stubAgent();
        when(store.complete(turn.id(), reply)).thenThrow(new IllegalStateException("synthetic persistence failure"));
        streaming.send(turn, emitter);
        assertEquals(List.of("accepted", "delta", "error"), events);
        verify(store).fail(turn.id());
    }
}
