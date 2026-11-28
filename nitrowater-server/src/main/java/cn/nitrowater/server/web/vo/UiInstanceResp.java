package cn.nitrowater.server.web.vo;

import tools.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * One instance in the browser's instance list: registry metadata plus live in-memory state.
 *
 * @param instanceId  V-generated UUID
 * @param displayName editable display name
 * @param keyId       credential kid owning the instance
 * @param ownerUid    logical owner uid
 * @param bootId      last reported process UUID
 * @param lastSeenAt  last heartbeat time
 * @param online      whether a V command stream is currently open
 * @param viewers     browser viewers watching this instance
 * @param status      last status payload (may be {@code null})
 */
public record UiInstanceResp(
        String instanceId,
        String displayName,
        String keyId,
        Long ownerUid,
        String bootId,
        Instant lastSeenAt,
        boolean online,
        int viewers,
        JsonNode status) {
}
