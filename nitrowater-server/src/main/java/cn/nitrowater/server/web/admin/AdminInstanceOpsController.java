package cn.nitrowater.server.web.admin;

import cn.nitrowater.lib.api.ApiResponse;
import cn.nitrowater.server.service.instance.InstanceOpsService;
import cn.nitrowater.server.web.vo.InstanceActiveUserRow;
import cn.nitrowater.server.web.vo.InstanceOpsSummary;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only operations view for the VeloChatX integration.
 *
 * <p>Lives under {@code /api/admin/**} (chain-level role rule) and additionally requires
 * {@code ROLE_ADMIN} at method level. The kill switch itself is deployment configuration, so this
 * controller only reports its current state.</p>
 */
@RestController
@RequestMapping("/api/admin/instance-ops")
@PreAuthorize("hasAuthority('ROLE_ADMIN')")
public class AdminInstanceOpsController {

    private final InstanceOpsService ops;

    public AdminInstanceOpsController(InstanceOpsService ops) {
        this.ops = ops;
    }

    /**
     * @param days reporting window in days (clamped by the service)
     * @return the counters rendered as summary cards
     */
    @GetMapping("/summary")
    public ApiResponse<InstanceOpsSummary> summary(@RequestParam(defaultValue = "7") int days) {
        return ApiResponse.success(ops.summary(days));
    }

    /**
     * @param days reporting window in days
     * @param q    optional username / nickname / uid keyword
     * @param page zero-based page index
     * @param size page size
     * @return one page of active owners
     */
    @GetMapping("/active-users")
    public ApiResponse<Page<InstanceActiveUserRow>> activeUsers(
            @RequestParam(defaultValue = "7") int days,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(ops.activeUsers(days, q, page, size));
    }
}
