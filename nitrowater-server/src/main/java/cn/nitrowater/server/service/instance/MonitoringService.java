package cn.nitrowater.server.service.instance;

import cn.nitrowater.server.infra.entity.InstanceCommandAudit;
import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.entity.InstanceRegistry;
import cn.nitrowater.server.infra.enums.InstanceCommandResult;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.infra.repository.InstanceCommandAuditRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * The single monitoring logic shared by the browser UI and (later) AI tools.
 *
 * <p>Commands go N → V over the persistent SSE; results come back as an HTTP POST and resolve an
 * in-memory future. MySQL only receives command metadata — never parameters, status snapshots or
 * player data.</p>
 */
@Service
public class MonitoringService {

    private static final Pattern METHOD = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");
    private static final long PENDING_TIMEOUT_MS = 10_000L;
    private static final long DEFAULT_QUERY_TIMEOUT_MS = 8_000L;

    private final InstanceSessionRegistry sessions;
    private final InstanceCommandAuditRepository audits;

    public MonitoringService(InstanceSessionRegistry sessions, InstanceCommandAuditRepository audits) {
        this.sessions = sessions;
        this.audits = audits;
    }

    /** @return the last in-memory status snapshot for an instance, or {@code null} */
    public InstanceSessionRegistry.StatusSnapshot snapshot(InstanceKey key) {
        return sessions.snapshot(key);
    }

    /**
     * Dispatches one RPC command to V and records its metadata.
     *
     * @param credential authenticated credential owning the instance
     * @param row        registry row of the target
     * @param method     V-side whitelisted method name
     * @param params     JSON parameters (may be {@code null})
     * @param issuedBy   uid of the admin who issued the command, or {@code null} for system calls
     * @return the command id and the future resolved by the result POST
     */
    public Dispatched dispatch(InstanceCredential credential, InstanceRegistry row, String method,
            JsonNode params, Long issuedBy) {
        if (method == null || !METHOD.matcher(method).matches()) {
            throw InstanceException.badProtocol("Invalid RPC method: " + method);
        }
        InstanceKey key = InstanceKey.of(row);
        String commandId = UUID.randomUUID().toString();
        InstanceSessionRegistry.CommandFrame frame =
                sessions.nextFrame(key, commandId, method, params);

        InstanceCommandAudit audit = new InstanceCommandAudit();
        audit.setCommandId(commandId);
        audit.setKeyId(credential.getKeyId());
        audit.setInstanceId(row.getInstanceId());
        audit.setMethod(method);
        audit.setIssuedBy(issuedBy);
        audit.setIssuedAt(Instant.now());
        audits.save(audit);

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
        return new Dispatched(commandId, future);
    }

    /**
     * Dispatches a command and waits for V's answer. Uses the freshness trade-off documented in the
     * design: callers should try {@link #snapshot(InstanceKey)} first and only call this on a miss.
     *
     * @param credential authenticated credential
     * @param row        target instance
     * @param method     RPC method
     * @param params     JSON parameters
     * @param issuedBy   admin uid, may be {@code null}
     * @return the reported result
     */
    public InstanceSessionRegistry.CommandResult liveQuery(InstanceCredential credential,
            InstanceRegistry row, String method, JsonNode params, Long issuedBy) {
        Dispatched dispatched = dispatch(credential, row, method, params, issuedBy);
        try {
            return dispatched.future().get(DEFAULT_QUERY_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            timeoutAudit(dispatched.commandId());
            throw InstanceException.offline("Instance did not answer in time: " + row.getInstanceId());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw InstanceException.offline("Interrupted while waiting for instance result");
        } catch (ExecutionException ex) {
            throw InstanceException.offline("Instance result failed: " + row.getInstanceId());
        }
    }

    /**
     * Resolves a command with V's result and updates its audit row.
     *
     * @param commandId command id from the SSE frame
     * @param code      {@code OK} / {@code ERROR} / {@code TIMEOUT} (case-insensitive)
     * @param data      result payload, stays in memory
     * @param error     optional error text
     * @return the instance key that received the command, if known
     */
    @Transactional
    public InstanceKey complete(String commandId, String code, JsonNode data, String error) {
        InstanceCommandResult resultCode = parseResult(code);
        InstanceKey key = sessions.instanceKeyFor(commandId);
        InstanceSessionRegistry.PendingCommand pending =
                sessions.completePending(new InstanceSessionRegistry.CommandResult(
                        commandId, resultCode.name(), data, error, Instant.now()));
        if (pending != null) {
            key = pending.key();
        }
        audits.findByCommandId(commandId).ifPresent(audit -> {
            audit.setResult(resultCode);
            audits.save(audit);
        });
        return key;
    }

    /** Marks an unanswered command as timed out in the audit table. */
    @Transactional
    public void timeoutAudit(String commandId) {
        audits.findByCommandId(commandId).ifPresent(audit -> {
            audit.setResult(InstanceCommandResult.TIMEOUT);
            audits.save(audit);
        });
    }

    /**
     * @param code wire result code
     * @return the enum value
     * @throws InstanceException when the code is unknown
     */
    private static InstanceCommandResult parseResult(String code) {
        if (code == null) {
            throw InstanceException.badProtocol("Command result is required");
        }
        try {
            return InstanceCommandResult.valueOf(code.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw InstanceException.badProtocol("Unknown command result: " + code);
        }
    }

    /**
     * @param commandId command id
     * @param future    future resolved by the result POST
     */
    public record Dispatched(String commandId,
                             CompletableFuture<InstanceSessionRegistry.CommandResult> future) {
    }
}
