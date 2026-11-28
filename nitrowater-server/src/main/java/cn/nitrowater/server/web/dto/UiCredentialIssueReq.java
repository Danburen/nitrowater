package cn.nitrowater.server.web.dto;

import cn.nitrowater.server.infra.enums.InstanceScope;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Set;

/**
 * Payload for a signed-in user issuing their own instance api-key.
 *
 * <p>Deliberately has no {@code ownerUid}: the owner is always taken from the browser session so a
 * caller cannot mint a key for somebody else. An empty scope selection grants every scope, matching
 * the admin issuance contract.</p>
 *
 * @param remark optional purpose / machine hint
 * @param scopes optional scope codes; unknown codes are rejected, empty means all scopes
 */
public record UiCredentialIssueReq(
        @Size(max = 255) String remark,
        List<String> scopes) {

    /**
     * @return the validated, de-duplicated scopes to grant
     * @throws cn.nitrowater.server.infra.exception.InstanceException when a scope code is unknown
     */
    public Set<InstanceScope> toScopes() {
        return InstanceCredentialCreateReq.parseScopes(scopes);
    }
}
