package cn.nitrowater.server.web.ui;

import cn.nitrowater.core.infrastructure.security.CurrentUser;
import cn.nitrowater.lib.api.ApiResponse;
import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.enums.InstanceCredentialStatus;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.service.instance.InstanceCredentialService;
import cn.nitrowater.server.service.instance.InstanceRegistryService;
import cn.nitrowater.server.web.dto.InstanceCredentialRenameReq;
import cn.nitrowater.server.web.dto.InstanceRenameReq;
import cn.nitrowater.server.web.dto.UiCredentialIssueReq;
import cn.nitrowater.server.web.vo.InstanceCredentialIssueResp;
import cn.nitrowater.server.web.vo.InstanceCredentialResp;
import cn.nitrowater.server.web.vo.InstanceRegistryResp;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Self-service api-key and instance management for every signed-in account.
 *
 * <p>The admin console keeps its own {@code /api/admin/instance-credentials} endpoints for issuing
 * keys on behalf of other users and for seeing every key. Here the owner is always the current
 * session uid — no request field can override it — and every row is resolved through
 * {@link InstanceCredentialService#requireOwned(Long, Long)} before being read or mutated.</p>
 */
@RestController
@RequestMapping("/api/ui/instance-credentials")
public class UiInstanceCredentialController {

    private final InstanceCredentialService credentialService;
    private final InstanceRegistryService registryService;

    public UiInstanceCredentialController(InstanceCredentialService credentialService,
            InstanceRegistryService registryService) {
        this.credentialService = credentialService;
        this.registryService = registryService;
    }

    /**
     * Lists only the caller's credentials; masked exactly like the admin view.
     *
     * <p>Revoked keys are omitted unless {@code status=REVOKED} is asked for: destroying a key
     * takes it out of the user's default list while the row stays available for the filter.</p>
     *
     * @param keyword optional kid / prefix / remark substring
     * @param status  optional lifecycle filter; omitted hides revoked keys
     * @param page    zero-based page index
     * @param size    page size
     * @param auth    browser session
     * @return one page of the caller's credentials
     */
    @GetMapping
    public ApiResponse<Page<InstanceCredentialResp>> list(
            @RequestParam(name = "q", required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication auth) {
        long uid = CurrentUser.requireUid(auth);
        return ApiResponse.success(credentialService
                .listByOwner(uid, keyword, parseStatus(status), page, size)
                .map(InstanceCredentialResp::from));
    }

    /**
     * Issues a key owned by the caller. The plaintext is returned only in this response.
     *
     * @param request issuance payload (remark only; never an owner uid)
     * @param auth    browser session
     * @return the masked credential plus the one-time plaintext key
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<InstanceCredentialIssueResp> issue(
            @Valid @RequestBody UiCredentialIssueReq request, Authentication auth) {
        long uid = CurrentUser.requireUid(auth);
        return ApiResponse.success(InstanceCredentialIssueResp.from(
                credentialService.issue(request.remark(), uid)));
    }

    /**
     * Revokes one of the caller's keys. Bound instances stay registered but stop authenticating.
     *
     * @param id   credential primary key
     * @param auth browser session
     * @return the updated masked credential
     */
    @PostMapping("/{id}/revoke")
    public ApiResponse<InstanceCredentialResp> revoke(@PathVariable Long id, Authentication auth) {
        InstanceCredential credential = credentialService.requireOwned(id, CurrentUser.requireUid(auth));
        return ApiResponse.success(InstanceCredentialResp.from(credentialService.revoke(credential.getId())));
    }

    /**
     * Renames one of the caller's keys (updates its note; blank clears it).
     *
     * @param id      credential primary key
     * @param request new remark
     * @param auth    browser session
     * @return the updated masked credential
     */
    @PostMapping("/{id}/rename")
    public ApiResponse<InstanceCredentialResp> rename(
            @PathVariable Long id,
            @Valid @RequestBody InstanceCredentialRenameReq request,
            Authentication auth) {
        InstanceCredential credential = credentialService.requireOwned(id, CurrentUser.requireUid(auth));
        return ApiResponse.success(InstanceCredentialResp.from(
                credentialService.rename(credential.getId(), request.remark())));
    }

    /**
     * Lists the live instances bound to one of the caller's keys.
     *
     * @param id      credential primary key
     * @param keyword optional display name / UUID / boot id substring
     * @param page    zero-based page index
     * @param size    page size
     * @param auth    browser session
     * @return one page of instances
     */
    @GetMapping("/{id}/instances")
    public ApiResponse<Page<InstanceRegistryResp>> instances(
            @PathVariable Long id,
            @RequestParam(name = "q", required = false) String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication auth) {
        InstanceCredential credential = credentialService.requireOwned(id, CurrentUser.requireUid(auth));
        return ApiResponse.success(registryService.list(credential, keyword, page, size)
                .map(InstanceRegistryResp::from));
    }

    /**
     * Renames an instance bound to one of the caller's keys.
     *
     * @param id          credential primary key
     * @param instanceId  instance UUID
     * @param request     new display name
     * @param auth        browser session
     * @return the updated instance
     */
    @PostMapping("/{id}/instances/{instanceId}/rename")
    public ApiResponse<InstanceRegistryResp> rename(
            @PathVariable Long id,
            @PathVariable String instanceId,
            @Valid @RequestBody InstanceRenameReq request,
            Authentication auth) {
        InstanceCredential credential = credentialService.requireOwned(id, CurrentUser.requireUid(auth));
        return ApiResponse.success(InstanceRegistryResp.from(
                registryService.rename(credential, instanceId, request.displayName())));
    }

    /**
     * Removes an instance bound to one of the caller's keys, releasing its slot.
     *
     * @param id         credential primary key
     * @param instanceId instance UUID
     * @param auth       browser session
     * @return an empty success envelope
     */
    @PostMapping("/{id}/instances/{instanceId}/remove")
    public ApiResponse<Void> remove(
            @PathVariable Long id, @PathVariable String instanceId, Authentication auth) {
        InstanceCredential credential = credentialService.requireOwned(id, CurrentUser.requireUid(auth));
        registryService.remove(credential, instanceId);
        return ApiResponse.success();
    }

    /** @return the status named by {@code value}, or {@code null} when absent */
    private static InstanceCredentialStatus parseStatus(String value) {
        try {
            return InstanceCredentialStatus.parse(value);
        } catch (IllegalArgumentException ex) {
            throw InstanceException.badProtocol("Unknown credential status: " + value);
        }
    }
}
