package cn.nitrowater.core.application.auth;

import org.springframework.transaction.annotation.Transactional;
import cn.nitrowater.core.api.auth.VerifyChannel;
import cn.nitrowater.core.api.auth.VerifyScene;
import cn.nitrowater.core.api.req.auth.RegisterRequest;
import cn.nitrowater.core.infrastructure.domain.user.User;

public interface RegisterService {
    /**
     * Registers a normal account from the public registration form.
     *
     * <p>Email is the required primary identifier and is proven by an email verification code.
     * Phone numbers are optional bindings added later from the user center, never a registration
     * identifier.</p>
     *
     * @param body    verified email + username (required), optional password
     * @param codeKey cookie key of the code sent to the email target
     * @return the persisted {@link User}
     */
    @Transactional
    User register(RegisterRequest body, String codeKey);

    @Transactional
    User autoRegister(String target, VerifyChannel channel, VerifyScene scene, String codeKey, String code, String deviceFp);
}
