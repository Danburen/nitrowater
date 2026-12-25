package cn.nitrowater.account.web.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import cn.nitrowater.core.api.req.auth.DeviceInfo;

/**
 * Initial email binding request. No step-up re-auth token is required for the first verified
 * email; ownership is proven by the code sent to the address itself. {@code email} may be omitted
 * to resend the code to an existing unverified address.
 */
@Data
public class EmailBindReq {
    @Email
    @Size(max = 254)
    private String email;
    @NotNull
    private DeviceInfo deviceInfo;
}
