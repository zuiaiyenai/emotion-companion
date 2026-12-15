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
    private final AccountMapper accounts = mock(AccountMapper.class);

    @org.junit.jupiter.api.BeforeEach
    void activeAccount() {
        when(accounts.active("owner")).thenReturn(true);
    }
    private final ChatStreaming streaming = new ChatStreaming(store, agent, mock(ThreadPoolExecutor.class), new SimpleMeterRegistry(), accounts);
    private final BeginTurn turn = new BeginTurn("turn", new AgentInput("你好", List.of(), List.of(), null));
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

    private static long deadline() {
        return System.nanoTime() + ChatStreaming.AGENT_NANOS;
    }

    @Test
    void exhaustedQueueBudgetNeverStartsTheAgent() {
        streaming.send("owner", turn, emitter, System.nanoTime() - 1);
        assertEquals(List.of("accepted", "error"), events);
        verifyNoInteractions(agent);
        verify(store).fail(turn.id());
        verify(store, never()).complete(any(), any());
    }

    @Test
    void upstreamTimeoutFailsTurnWithoutSendingDraftOrDone() throws Exception {
        when(agent.stream(any(), any(), anyLong())).thenThrow(new ApiException(504, "agent_timeout"));
        streaming.send("owner", turn, emitter, deadline());
        assertEquals(List.of("accepted", "error"), events);
        verify(store).fail(turn.id());
        verify(store, never()).complete(any(), any());
    }

    private void stubAgent() throws Exception {
        when(agent.stream(eq(turn.input()), any(), anyLong())).thenAnswer(call -> {
            call.<AgentClient.DeltaSink>getArgument(1).accept(reply.text());
            return reply;
        });
    }

    @Test
    void doneFollowsSuccessfulCompletionTransaction() throws Exception {
        stubAgent();
        when(store.complete(turn.id(), reply)).thenAnswer(call -> { events.add("commit"); return true; });
        streaming.send("owner", turn, emitter, deadline());
        assertEquals(List.of("accepted", "delta", "commit", "done"), events);
        verify(store, never()).fail(any());
    }

    @Test
    void deletedAccountStopsActiveStreamBeforeReturningModelOutput() throws Exception {
        stubAgent();
        when(accounts.active("owner")).thenReturn(true, false);
        streaming.send("owner", turn, emitter, deadline());
        assertEquals(List.of("accepted", "error"), events);
        verify(store, never()).complete(any(), any());
    }

    @Test
    void persistenceFailureEmitsErrorAndMarksTurnFailed() throws Exception {
        stubAgent();
        when(store.complete(turn.id(), reply)).thenThrow(new IllegalStateException("synthetic persistence failure"));
        streaming.send("owner", turn, emitter, deadline());
        assertEquals(List.of("accepted", "delta", "error"), events);
        verify(store).fail(turn.id());
    }

    @Test
    void acceptedCapacityIsRequiredBeforeAnyBusinessWrite() {
        var pool = mock(ThreadPoolExecutor.class);
        doThrow(new java.util.concurrent.RejectedExecutionException()).when(pool).execute(any());
        var service = new ChatStreaming(store, agent, pool, new SimpleMeterRegistry(), accounts);
        var error = assertThrows(ApiException.class,
                () -> service.start("c", "owner", new Send("hello", "synthetic-client-id")));
        assertEquals(503, error.status);
        assertNull(error.turnId);
        var response = new ApiErrors(new SimpleMeterRegistry()).error(error);
        assertEquals("2", response.getHeaders().getFirst("Retry-After"));
        assertEquals("agent_busy", response.getBody().get("code"));
        verifyNoInteractions(store, agent);
    }

    @Test
    void expiredOrAlreadyCompletedTurnCannotEmitAnotherDone() throws Exception {
        stubAgent();
        when(store.complete(turn.id(), reply)).thenReturn(false);
        streaming.send("owner", turn, emitter, deadline());
        assertEquals(List.of("accepted", "delta", "error"), events);
        verify(store).fail(turn.id());
    }

    @Test
    void disconnectedClientCannotCommitAnIncompleteTurn() throws Exception {
        var broken = mock(SseEmitter.class);
        doNothing().doThrow(new java.io.IOException("closed")).when(broken).send(any(SseEmitter.SseEventBuilder.class));
        stubAgent();
        streaming.send("owner", turn, broken, deadline());
        verify(store).fail(turn.id());
        verify(store, never()).complete(any(), any());
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void servletTimeoutCancelsQueuedWorkButPreservesAnAlreadyCommittedTurn(boolean queued) throws Exception {
        var pool = mock(ThreadPoolExecutor.class);
        var service = new ChatStreaming(store, agent, pool, new SimpleMeterRegistry(), accounts);
        var request = new Send("合成消息", "synthetic-client-id");
        when(store.begin("c", "owner", request)).thenReturn(turn);
        when(store.complete(turn.id(), reply)).thenReturn(true);
        stubAgent();
        try (var construction = mockConstruction(SseEmitter.class)) {
            var result = service.start("c", "owner", request);
            assertSame(construction.constructed().get(0), result);
            var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(pool).execute(task.capture());
            var timeout = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(result).onTimeout(timeout.capture());
            if (!queued) task.getValue().run();
            timeout.getValue().run();
            if (queued) {
                task.getValue().run();
                verify(store).fail(turn.id());
                verify(store, never()).complete(any(), any());
                verifyNoInteractions(agent);
            } else {
                verify(store).complete(turn.id(), reply);
                verify(store, never()).fail(any());
            }
        }
    }
}
