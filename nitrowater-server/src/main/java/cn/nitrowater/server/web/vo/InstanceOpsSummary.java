package cn.nitrowater.server.web.vo;

/**
 * Admin overview of the VeloChatX integration, computed from persisted metadata only.
 *
 * <p>"Active" means a live instance reported a heartbeat inside the selected UTC window; it is not
 * an online-player count (status payloads stay in memory). Commands with no result yet are excluded
 * from the OK/ERROR/TIMEOUT breakdown.</p>
 *
 * @param integrationEnabled whether the deployment currently accepts plugin traffic
 * @param days               effective reporting window in days
 * @param credentials        total issued api-keys
 * @param activeCredentials  keys in ACTIVE state
 * @param revokedCredentials keys in REVOKED state
 * @param instances          total registered instances, including removed ones
 * @param liveInstances      instances that were never removed
 * @param activeInstances    live instances that reported inside the window
 * @param activeUsers        distinct owners of those instances
 * @param commands           commands issued inside the window
 * @param okCommands         commands that completed successfully
 * @param errorCommands      commands that reported an error
 * @param timeoutCommands    commands that timed out
 */
public record InstanceOpsSummary(
        boolean integrationEnabled,
        int days,
        long credentials,
        long activeCredentials,
        long revokedCredentials,
        long instances,
        long liveInstances,
        long activeInstances,
        long activeUsers,
        long commands,
        long okCommands,
        long errorCommands,
        long timeoutCommands) {
}
