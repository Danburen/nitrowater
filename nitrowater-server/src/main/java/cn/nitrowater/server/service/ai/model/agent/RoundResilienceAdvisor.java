package cn.nitrowater.server.service.ai.model.agent;

import cn.nitrowater.server.infra.exception.AiTurnTimeoutException;
import cn.nitrowater.server.service.ai.agent.AiStreamChunk;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import reactor.core.publisher.Flux;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Per-round timeout and retry for the streaming tool loop.
 *
 * <p>It sits inside {@link ToolCallingAdvisor}, so it wraps each model round separately: the
 * timeout is recomputed from the remaining whole-turn budget on every attempt, and a transient
 * provider failure is retried only while nothing visible has reached the client. A replay after
 * the first token would duplicate text the browser already rendered.</p>
 */
final class RoundResilienceAdvisor implements StreamAdvisor {

    private static final int ORDER = ToolCallingAdvisor.DEFAULT_ORDER + 10;

    private final AgentTurnControl control;
    private final int retryAttempts;
    private final long retryBackoffMs;

    /**
     * @param control        per-turn deadline and cancellation state
     * @param retryAttempts  extra provider attempts after an invisible failure
     * @param retryBackoffMs pause between those attempts
     */
    RoundResilienceAdvisor(AgentTurnControl control, int retryAttempts, long retryBackoffMs) {
        this.control = control;
        this.retryAttempts = retryAttempts;
        this.retryBackoffMs = retryBackoffMs;
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest chatClientRequest,
            StreamAdvisorChain streamAdvisorChain) {
        return Flux.defer(() -> {
            AtomicBoolean emitted = new AtomicBoolean();
            return Flux.defer(() -> {
                        long left = this.control.remainingNanos();
                        if (left <= 0) {
                            return Flux.error(this.control.turnTimeout());
                        }
                        // nextStream() consumes the chain's advisor deque, so a retry needs a
                        // fresh chain copy rather than resubscribing the exhausted one.
                        StreamAdvisorChain next = streamAdvisorChain.copy(this);
                        return next.nextStream(chatClientRequest)
                                .timeout(Duration.ofNanos(left))
                                .doOnNext(response -> markVisible(emitted, response));
                    })
                    .onErrorMap(TimeoutException.class, error -> this.control.turnTimeout())
                    .retryWhen(retryBeforeFirstToken(emitted));
        });
    }

    /**
     * @param emitted whether this round has already published a visible chunk
     * @return retry policy; a no-op when retries are disabled
     */
    private Retry retryBeforeFirstToken(AtomicBoolean emitted) {
        return Retry.backoff(Math.max(1, this.retryAttempts), Duration.ofMillis(this.retryBackoffMs))
                .filter(error -> this.retryAttempts > 0
                        && !emitted.get()
                        && !(error instanceof AiTurnTimeoutException))
                .onRetryExhaustedThrow((spec, signal) -> signal.failure());
    }

    private static void markVisible(AtomicBoolean emitted, ChatClientResponse response) {
        if (AiStreamChunk.from(response.chatResponse()).hasVisiblePayload()) {
            emitted.set(true);
        }
    }

    @Override
    public String getName() {
        return "Nitro round resilience";
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
