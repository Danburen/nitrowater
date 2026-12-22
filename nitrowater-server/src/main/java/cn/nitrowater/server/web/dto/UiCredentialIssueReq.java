package cn.nitrowater.server.web.dto;

import jakarta.validation.constraints.Size;

/**
 * Payload for a signed-in user issuing their own instance api-key.
 *
 * <p>Deliberately has no {@code ownerUid}: the owner is always taken from the browser session so a
 * caller cannot mint a key for somebody else.</p>
 *
 * @param remark optional purpose / machine hint
 */
public record UiCredentialIssueReq(@Size(max = 255) String remark) {
}
