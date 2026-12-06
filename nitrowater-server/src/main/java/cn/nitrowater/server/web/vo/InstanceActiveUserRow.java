package cn.nitrowater.server.web.vo;

import java.time.Instant;

/**
 * One row of the admin active-user report.
 *
 * @param uid           logical account uid
 * @param username      mirrored username, or {@code null} when no business mirror exists
 * @param nickname      mirrored nickname, or {@code null} when no business mirror exists
 * @param instanceCount live instances that reported inside the window
 * @param lastSeenAt    most recent heartbeat inside the window
 */
public record InstanceActiveUserRow(
        Long uid,
        String username,
        String nickname,
        long instanceCount,
        Instant lastSeenAt) {
}
