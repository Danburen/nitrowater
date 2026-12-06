package cn.nitrowater.server.web;

import cn.nitrowater.core.infrastructure.security.CurrentUser;

import cn.nitrowater.lib.utils.JsonUtil;
import cn.nitrowater.server.service.ai.agent.AgentTurnService;
import cn.nitrowater.server.service.ai.model.agent.AgentEventSink;
import cn.nitrowater.server.service.ai.model.agent.AgentStreamHandle;
import cn.nitrowater.server.web.dto.AiAgentReq;
import cn.nitrowater.server.web.sse.SseKeepAlive;
import cn.nitrowater.server.web.vo.AiAgentResp;
import cn.nitrowater.server.web.vo.AiSkillResp;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.security.Principal;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Agent endpoints.
 *
 * <ul>
 *   <li>{@code GET  /api/ai/skills} — available skills for the picker;</li>
 *   <li>{@code POST /api/ai/agent/chat} — one agent turn with tools;</li>
 *   <li>{@code POST /api/ai/agent/chat/stream} — SSE: {@code conversation} → {@code start} →
 *       {@code step}* / {@code delta}* (interleaved) → {@code sources} → {@code tools} →
 *       {@code skills} → {@code done}.</li>
 * </ul>
 *
 * <p>This controller is transport only: it authenticates the caller, opens the SSE response and
 * adapts it to {@link AgentEventSink}. Conversation persistence, moderation, token accounting and
 * the turn protocol live in {@link AgentTurnService}.</p>
 */
@RestController
public class AiAgentController {

    /** Upper bound on a streamed turn, after which the turn keeps persisting without writing. */
    private static final long STREAM_TIMEOUT_MS = 180_000L;

    private final AgentTurnService turnService;
    private final TaskScheduler scheduler;

    public AiAgentController(AgentTurnService turnService, TaskScheduler scheduler) {
        this.turnService = turnService;
        this.scheduler = scheduler;
    }

    /** Login: list skills for the chat picker. */
    @GetMapping("/api/ai/skills")
    public List<AiSkillResp> listSkills() {
        return turnService
                .pickerSkills().stream()
                .map(AiSkillResp::fromPicker)
                .toList();
    }

    /** Login: one complete agent turn (no streaming). */
    @PostMapping("/api/ai/agent/chat")
    public AiAgentResp chat(@Valid @RequestBody AiAgentReq request, Principal principal) {
        return AiAgentResp.from(
                turnService.chat(
                        CurrentUser.requireUid(principal),
                        request.toCommand()
                )
        );
    }

    /**
     * Login: stream one agent turn.
     * The client will never see the rest of a disconnect: keep persisting without writing,
     * then release the async request. onCompletion fires on our own complete() as well, which
     * is harmless because the turn is already stored by then.
     *
     * <p>The handler returns as soon as the leading frames are written, which lets Spring MVC
     * initialize the async response immediately; the turn itself is assembled on a worker thread
     * by {@link AgentTurnService}.</p>
     *
     * <p>A comment frame is written every {@link SseKeepAlive} interval. Tool calls can keep the
     * model silent for tens of seconds, and both nginx and an ELB close an idle upstream response
     * after 60s by default — the ping is what keeps the browser's stream attached.</p>
     */
    @PostMapping(value = "/api/ai/agent/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody AiAgentReq request, Principal principal) {
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        AgentStreamHandle handle = turnService.stream(
                CurrentUser.requireUid(principal),
                request.toCommand(),
                new SseAgentSink(emitter)
        );

        // One release path for completion, error and timeout: the keep-alive task has to stop with
        // the stream, otherwise it keeps writing comments to a finished response.
        AtomicReference<ScheduledFuture<?>> keepAlive = new AtomicReference<>();
        AtomicBoolean closed = new AtomicBoolean(false);
        Runnable stop = () -> {
            if (closed.compareAndSet(false, true)) {
                ScheduledFuture<?> task = keepAlive.get();
                if (task != null) {
                    task.cancel(true);
                }
                handle.cancel();
            }
        };
        emitter.onCompletion(stop);
        emitter.onError(error -> stop.run());
        emitter.onTimeout(() -> {
            stop.run();
            emitter.complete();
        });
        ScheduledFuture<?> task = SseKeepAlive.start(scheduler, emitter, stop);
        keepAlive.set(task);
        // The turn may end before the scheduler is armed; cancel the task we just created instead of
        // leaving a ping loop behind.
        if (closed.get() && task != null) {
            task.cancel(true);
        }
        return emitter;
    }

    /**
     * SSE adapter of {@link AgentEventSink}: serialises payloads to JSON frames and treats a broken
     * connection as "client gone" instead of failing the turn.
     *
     * <p>The payload is kept as an {@code Object} so the service can pass a {@code Map} directly
     * while the frame still carries the JSON text the browser expects; passing a pre-serialised
     * {@code String} would double-encode it.</p>
     */
    private record SseAgentSink(SseEmitter emitter) implements AgentEventSink {

        @Override
        public boolean send(String event, Object payload) {
            try {
                emitter.send(SseEmitter.event().name(event).data(JsonUtil.toJson(payload)));
                return true;
            } catch (Exception ex) {
                return false;
            }
        }

        @Override
        public void complete() {
            emitter.complete();
        }
    }
}
