package cn.nitrowater.server.web.vo;

/**
 * Heartbeat answer; also tells V whether to enable the 5s status report.
 *
 * @param v               protocol version
 * @param instanceId      registered instance UUID
 * @param displayName     N-assigned (admin-editable) name
 * @param serverTime      server clock, epoch milliseconds
 * @param viewers         number of browser sessions watching this instance
 * @param reportIntervalMs {@code 30000} with no viewers, {@code 5000} otherwise
 * @param instanceState   {@code IDLE} before the first status, {@code ACTIVE} afterwards
 */
public record InstanceHeartbeatResp(
        int v,
        String instanceId,
        String displayName,
        long serverTime,
        int viewers,
        int reportIntervalMs,
        String instanceState) {
}
