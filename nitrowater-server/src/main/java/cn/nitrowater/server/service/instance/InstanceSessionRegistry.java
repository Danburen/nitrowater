package cn.nitrowater.server.service.instance;

import cn.nitrowater.server.infra.exception.InstanceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Process-local state of the VeloChatX instance connection protocol.
 *
 * <p>Nothing here is persisted: live command streams, pending query futures and the short replay
 * buffer are process-local. The registry and credentials in MySQL hold ownership metadata only;
 * monitoring payloads and player data never reach the database.</p>
 */
@Component
@Slf4j
public final class InstanceSessionRegistry {

    private static final int REPLAY_LIMIT = 100;
    private static final Duration PENDING_TTL = Duration.ofMinutes(10);

    private final ConcurrentHashMap<InstanceKey, InstanceStream> streams = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<InstanceKey, Deque<CommandFrame>> replayBuffer = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PendingCommand> pending = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, RecentCommand> recentCommands = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<InstanceKey, AtomicLong> sequences = new ConcurrentHashMap<>();

    /** Result routing that survives a future expiring, but is still pruned with the same TTL. */
    private record RecentCommand(InstanceKey key, Instant createdAt) {
    }

    /** Live V-side command stream for one instance. */
    public static final class InstanceStream {
        private final SseEmitter emitter;
        private final AtomicBoolean alive = new AtomicBoolean(true);

        private InstanceStream(SseEmitter emitter) {
            this.emitter = emitter;
        }

        /** @return whether the stream can still receive commands */
        public boolean isAlive() {
            return alive.get();
        }

        /** Marks the stream dead; idempotent so completion / error / timeout can share one cleanup. */
        public void markClosed() {
            alive.set(false);
        }
    }

    /** One command pushed to V over SSE. */
    public record CommandFrame(long eventId, String commandId, String method, JsonNode params, long issuedAt) {
    }

    /** Result posted back by V. */
    public record CommandResult(String commandId, String result, JsonNode data, String error,
                                Instant receivedAt) {
    }

    /** A command waiting for its result. */
    public record PendingCommand(InstanceKey key, CompletableFuture<CommandResult> future, Instant createdAt) {
    }

    /**
     * Opens the single command stream for an instance.
     *
     * <p>A dead stale stream is replaced silently (normal restart); a live second stream is a clone and
     * is rejected before the SSE response is committed.</p>
     *
     * @param key     instance identity
     * @param emitter the new SSE response
     * @return the registered stream
     * @throws InstanceException with {@code instance_conflict} when a live stream already exists
     */
    public InstanceStream open(InstanceKey key, SseEmitter emitter) {
        InstanceStream candidate = new InstanceStream(emitter);
        InstanceStream previous = streams.putIfAbsent(key, candidate);
        if (previous == null) {
            return candidate;
        }
        if (!previous.isAlive()) {
            streams.put(key, candidate);
            return candidate;
        }
        candidate.markClosed();
        throw InstanceException.conflict("Instance already has a live command stream: " + key.value());
    }

    /**
     * @param key    instance identity
     * @param stream stream returned by {@link #open(InstanceKey, SseEmitter)}
     */
    public void close(InstanceKey key, InstanceStream stream) {
        stream.markClosed();
        streams.remove(key, stream);
    }

    /** @return whether a live command stream exists for this instance */
    public boolean hasStream(InstanceKey key) {
        InstanceStream stream = streams.get(key);
        return stream != null && stream.isAlive();
    }

    /**
     * @param key        instance identity
     * @param commandId  globally unique command id
     * @param method     V-side RPC method name
     * @param params     RPC parameters (may be {@code null})
     * @return the frame with a per-instance monotonically increasing SSE event id
     */
    public CommandFrame nextFrame(InstanceKey key, String commandId, String method, JsonNode params) {
        long eventId = sequences.computeIfAbsent(key, ignored -> new AtomicLong()).incrementAndGet();
        CommandFrame frame = new CommandFrame(eventId, commandId, method, params, System.currentTimeMillis());
        recentCommands.put(commandId, new RecentCommand(key, Instant.now()));
        Deque<CommandFrame> buffer = replayBuffer.computeIfAbsent(key,
                ignored -> new ArrayDeque<>());
        synchronized (buffer) {
            buffer.addLast(frame);
            while (buffer.size() > REPLAY_LIMIT) {
                buffer.removeFirst();
            }
        }
        return frame;
    }

    /**
     * @param key         instance identity
     * @param lastEventId last SSE event id the client saw, or {@code -1} for a fresh connection
     * @return buffered frames newer than that id
     */
    public List<CommandFrame> replay(InstanceKey key, long lastEventId) {
        Deque<CommandFrame> buffer = replayBuffer.get(key);
        if (buffer == null) {
            return List.of();
        }
        List<CommandFrame> result = new ArrayList<>();
        synchronized (buffer) {
            for (CommandFrame frame : buffer) {
                if (frame.eventId() > lastEventId) {
                    result.add(frame);
                }
            }
        }
        return result;
    }

    /**
     * Pushes a command to V. A dead stream is cleaned up and converted into {@code instance_offline}.
     *
     * @param key   instance identity
     * @param frame command to send
     * @throws InstanceException when there is no usable stream
     */
    public void sendCommand(InstanceKey key, CommandFrame frame) {
        InstanceStream stream = streams.get(key);
        if (stream == null || !stream.isAlive()) {
            throw InstanceException.offline("Instance has no live command stream: " + key.value());
        }
        try {
            stream.emitter.send(SseEmitter.event()
                    .id(Long.toString(frame.eventId()))
                    .name("command")
                    .data(frame));
        } catch (Exception ex) {
            close(key, stream);
            throw InstanceException.offline("Command stream broke: " + key.value());
        }
    }

    /**
     * Completes a pending command.
     *
     * @param result V's result payload
     * @return the pending command, if it was still waiting
     */
    public PendingCommand completePending(CommandResult result) {
        PendingCommand entry = pending.remove(result.commandId());
        if (entry != null) {
            entry.future().complete(result);
        }
        return entry;
    }

    /** Abandons a pending command (timeout / cancellation). */
    public PendingCommand removePending(String commandId) {
        return pending.remove(commandId);
    }

    /** Registers a future for a dispatched command, pruning entries older than the TTL. */
    public void registerPending(String commandId, PendingCommand entry) {
        Instant cutoff = Instant.now().minus(PENDING_TTL);
        pending.forEach((id, value) -> {
            if (value.createdAt().isBefore(cutoff)) {
                pending.remove(id, value);
            }
        });
        recentCommands.forEach((id, value) -> {
            if (value.createdAt().isBefore(cutoff)) {
                recentCommands.remove(id, value);
            }
        });
        pending.put(commandId, entry);
    }

    /** @return the instance that received a command, even after its future has expired */
    public InstanceKey instanceKeyFor(String commandId) {
        RecentCommand recent = recentCommands.get(commandId);
        return recent == null ? null : recent.key();
    }
}
