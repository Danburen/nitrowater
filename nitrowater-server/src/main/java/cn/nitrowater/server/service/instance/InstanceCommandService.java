package cn.nitrowater.server.service.instance;

import cn.nitrowater.server.infra.entity.InstanceRegistry;
import cn.nitrowater.server.infra.exception.InstanceException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Minimal read-only command query against a VeloChatX instance.
 *
 * <p>Only the read-only {@code status} capability is exposed: the command goes N → V over the
 * persistent SSE channel, and V's result POST resolves the in-memory future. Nothing is persisted
 * here — monitoring snapshots, command history and parameters stay in memory.</p>
 */
@Service
public class InstanceCommandService {

    /** V answers quickly; keep the wait well below the BFF read timeout while still allowing retries. */
    private static final long RESULT_TIMEOUT_MS = 8_000L;
    private static final long PENDING_TIMEOUT_MS = 10_000L;
    private static final Set<String> RESULT_CODES = Set.of("OK", "ERROR", "TIMEOUT");

    private final InstanceSessionRegistry sessions;

    public InstanceCommandService(InstanceSessionRegistry sessions) {
        this.sessions = sessions;
    }

    /**
     * Dispatches the read-only {@code status} RPC and waits for its result.
     *
     * @param row    target instance
     * @param params optional RPC parameters (usually {@code null})
     * @return V's result frame
     * @throws InstanceException when the instance is offline or does not answer in time
     */
    public InstanceSessionRegistry.CommandResult queryStatus(InstanceRegistry row, JsonNode params) {
        InstanceKey key = InstanceKey.of(row);
        String commandId = UUID.randomUUID().toString();
        InstanceSessionRegistry.CommandFrame frame = sessions.nextFrame(key, commandId, "status", params);
        CompletableFuture<InstanceSessionRegistry.CommandResult> future = new CompletableFuture<>();
        future.orTimeout(PENDING_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .whenComplete((value, error) -> sessions.removePending(commandId));
        sessions.registerPending(commandId,
                new InstanceSessionRegistry.PendingCommand(key, future, Instant.now()));
        try {
            sessions.sendCommand(key, frame);
        } catch (RuntimeException ex) {
            future.cancel(true);
            sessions.removePending(commandId);
            throw ex;
        }
        try {
            return future.get(RESULT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            sessions.removePending(commandId);
            throw InstanceException.offline("Instance did not answer in time: " + row.getInstanceId());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw InstanceException.offline("Interrupted while waiting for instance result");
        } catch (ExecutionException ex) {
            throw InstanceException.offline("Instance result failed: " + row.getInstanceId());
        }
    }

    /**
     * Resolves a pending query with V's result frame.
     *
     * @param commandId command id from the SSE frame
     * @param code      {@code OK} / {@code ERROR} / {@code TIMEOUT} (case-insensitive)
     * @param data      result payload (kept in memory only)
     * @param error     optional error text
     * @return the instance key that received the command, if known
     */
    public InstanceKey complete(String commandId, String code, JsonNode data, String error) {
        String resultCode = parseResult(code);
        InstanceSessionRegistry.PendingCommand pending =
                sessions.completePending(new InstanceSessionRegistry.CommandResult(
                        commandId, resultCode, data, error, Instant.now()));
        return pending != null ? pending.key() : sessions.instanceKeyFor(commandId);
    }

    /**
     * @param code wire result code
     * @return the normalized enum name
     * @throws InstanceException when the code is unknown
     */
    private static String parseResult(String code) {
        if (code == null) {
            throw InstanceException.badProtocol("Command result is required");
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        if (!RESULT_CODES.contains(normalized)) {
            throw InstanceException.badProtocol("Unknown command result: " + code);
        }
        return normalized;
    }
}
