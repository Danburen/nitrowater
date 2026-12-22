package cn.nitrowater.server.web.vo;

import java.time.Instant;

/**
 * One instance in the browser's instance list.
 *
 * @param instanceId  V-generated UUID
 * @param displayName editable display name
 * @param keyId       credential kid owning the instance
 * @param ownerUid    logical owner uid
 * @param bootId      last reported process UUID
 * @param lastSeenAt  last heartbeat time
 * @param online      whether a V command stream is currently open
 */
public record UiInstanceResp(
        String instanceId,
        String displayName,
        String keyId,
        Long ownerUid,
        String bootId,
        Instant lastSeenAt,
        boolean online) {
}
