package cn.nitrowater.server.service.ai.model.agent;

import cn.nitrowater.server.infra.exception.AiTurnTimeoutException;
import cn.nitrowater.server.service.ai.agent.AiStreamChunk;
import cn.nitrowater.server.service.ai.model.usage.AiUsageTracker;
import org.springframework.ai.chat.model.ChatResponse;

import java.util.concurrent.CancellationException;

/**
 * State shared by the advisors of one agent turn.
 *
 * <p>The turn is a sequence of model rounds executed by Spring AI's {@code ToolCallingAdvisor}.
 * This object carries the pieces that belong to the application rather than to the advisor:
 * the per-turn deadline, the quota session, the round cap and the cancellation flag. Keeping it
 * outside the advisor makes every hook stateless with respect to the shared Spring bean and keeps
 * one turn's accounting out of another turn's stream.</p>
 *
 * <p>Usage is recorded from the aggregated response of each round, not from streamed chunks:
 * {@code ToolCallingAdvisor} stamps the accumulated usage of previous rounds onto later chunks,
 * so summing chunk usage would charge earlier rounds twice.</p>
 */
final class AgentTurnControl {

    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final AiUsageTracker session;
    private final AgentRun run;
    private final int maxRounds;
    private final long quotaFloorTokens;
    private final long turnTimeoutMs;
    private final long deadlineNanos;

    /** Completed model rounds; the round that produced a tool call is included. */
    private int rounds;

    /** Whether the model may be offered tools; cleared when the turn has to wrap up. */
    private boolean toolsAllowed;

    /**
     * @param session           quota accounting of this turn
     * @param run               live turn stream, or {@code null} on the non-streaming path
     * @param maxRounds         maximum number of tool-call rounds
     * @param quotaFloorTokens  below this remaining budget no new tool batch starts
     * @param turnTimeoutMs     wall-clock budget of the whole turn
     * @param deadlineNanos     {@link System#nanoTime()} value at which the turn must stop
     * @param hasTools          whether the turn was built with at least one tool callback
     */
    AgentTurnControl(AiUsageTracker session, AgentRun run, int maxRounds, long quotaFloorTokens,
            long turnTimeoutMs, long deadlineNanos, boolean hasTools) {
        this.session = session;
        this.run = run;
        this.maxRounds = maxRounds;
        this.quotaFloorTokens = quotaFloorTokens;
        this.turnTimeoutMs = turnTimeoutMs;
        this.deadlineNanos = deadlineNanos;
        this.toolsAllowed = hasTools;
    }

    /**
     * Called once before every model round.
     *
     * <p>Publishes the {@code thinking} marker for rounds after the first one (the transport
     * already opens the timeline with its own marker) and stops a turn whose client went away or
     * whose budget is gone.</p>
     */
    void beforeRound() {
        requireActive();
        requireBudget();
        this.rounds++;
        if (this.rounds > 1 && this.run != null) {
            this.run.step(AiStreamChunk.Step.thinking());
        }
    }

    /**
     * @throws CancellationException when the consumer has cancelled this turn
     */
    void requireActive() {
        if (this.run != null && this.run.cancelled()) {
            throw new CancellationException("agent turn cancelled");
        }
    }

    /**
     * Records the provider usage of one completed model round and commits it immediately.
     *
     * @param response aggregated response of the round, or {@code null}
     */
    void afterRound(ChatResponse response) {
        if (response != null && response.getMetadata() != null) {
            this.session.record(response.getMetadata().getUsage());
        }
        this.session.flush();
    }

    /**
     * @return whether the round that just completed already used the tool-call round budget
     */
    boolean roundCapReached() {
        return this.rounds > this.maxRounds;
    }

    /**
     * @return whether the daily budget is below the floor that still allows a tool batch
     */
    boolean quotaExhausted() {
        return this.quotaFloorTokens > 0 && this.session.remainingTokens() < this.quotaFloorTokens;
    }

    /** Stops offering tools for the remaining rounds of this turn. */
    void disableTools() {
        this.toolsAllowed = false;
    }

    /** @return whether the model may be offered tools in the next round */
    boolean toolsAllowed() {
        return this.toolsAllowed;
    }

    /**
     * @return nanoseconds left of the whole-turn budget
     */
    long remainingNanos() {
        return this.deadlineNanos - System.nanoTime();
    }

    /**
     * @throws AiTurnTimeoutException when the whole-turn budget is spent
     */
    void requireBudget() {
        if (remainingNanos() <= 0) {
            throw turnTimeout();
        }
    }

    /** @return the exception that reports an exhausted turn budget */
    AiTurnTimeoutException turnTimeout() {
        return new AiTurnTimeoutException(this.turnTimeoutMs);
    }

    /**
     * @param millis deadline expressed in milliseconds from now
     * @return a deadline that many milliseconds from now in {@link System#nanoTime()} units
     */
    static long deadlineAfter(long millis) {
        return System.nanoTime() + millis * NANOS_PER_MILLI;
    }
}
