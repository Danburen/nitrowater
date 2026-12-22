package cn.nitrowater.server.web.vo;

/**
 * Heartbeat answer: identity, display name and server clock.
 *
 * @param v             protocol version
 * @param instanceId    registered instance UUID
 * @param displayName   N-assigned (user-editable) name
 * @param serverTime    server clock, epoch milliseconds
 * @param instanceState always {@code RUNNING}; kept for the plugin's diagnostic log
 */
public record InstanceHeartbeatResp(
        int v,
        String instanceId,
        String displayName,
        long serverTime,
        String instanceState) {
}
