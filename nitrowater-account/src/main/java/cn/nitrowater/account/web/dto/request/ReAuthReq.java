package cn.nitrowater.account.web.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;
import cn.nitrowater.core.api.auth.VerifyChannel;
import cn.nitrowater.core.api.auth.VerifyScene;

@Data
public class ReAuthReq {
    @NotNull
    private VerifyScene scene;
    /** Optional channel; defaults to EMAIL when bound, otherwise SMS for legacy accounts. */
    private VerifyChannel channel;
}
