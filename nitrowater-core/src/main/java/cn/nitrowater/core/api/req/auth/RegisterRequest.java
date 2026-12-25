package cn.nitrowater.core.api.req.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import cn.nitrowater.core.api.auth.VerifyChannel;
import cn.nitrowater.lib.common.validation.StrongPassword;
import cn.nitrowater.lib.utils.StringUtil;

/**
 * Public registration payload. Email is the primary account identifier and must be proven by an
 * email verification code. Phone numbers are optional contact bindings added later from the user
 * center, never a registration identifier.
 */
@Data
public class RegisterRequest {

    /** Registration identifier: required and proven through the email verification code. */
    @NotBlank(message = "{valid.email_address.invalid}")
    @Email(message = "{valid.email_address.invalid}")
    @Size(max = 254, message = "{valid.email_address.invalid}")
    private String email;

    /**
     * Display name. It is also accepted for password login, so a value that looks like a phone
     * number is rejected: otherwise username resolution would be ambiguous with phone login.
     */
    @NotBlank(message = "{user.valid.username_invalid}")
    @Size(min = 4, max = 20, message = "{user.valid.username_invalid}")
    @Pattern(regexp = "^(?!1[3-9]\\d{9}$)[0-9a-zA-Z_]+$",
            message = "{user.valid.username_phone_reserved}")
    private String username;

    /**
     * Optional. A user may register with a code and set a password later; when present it must
     * satisfy {@link StrongPassword}. Blank input is normalized to {@code null} so the validator
     * and the service agree that no password was supplied.
     */
    @StrongPassword
    private String password;

    /**
     * Treats a blank password as absent while leaving a real password byte-for-byte intact.
     * Lombok skips generating a setter because this method already exists.
     *
     * @param password raw password from the request
     */
    public void setPassword(String password) {
        this.password = StringUtil.isBlank(password) ? null : password;
    }

    /**
     * Proof for the registration email. The code must come from
     * {@link VerifyChannel#EMAIL}, with the same address in {@code target}.
     */
    @NotNull
    private VerifyCodeDto verify;

    /**
     * Whether the user accepted the Terms of Service and Privacy Policy.
     *
     * <p>The checkbox is rendered on the registration form, but the rule is enforced here: an API
     * client that skips the UI must still be refused, and consent has to be something the server
     * observed rather than a line the page merely displayed.</p>
     */
    @AssertTrue(message = "{valid.terms.required}")
    private boolean agreed;

    /** @return whether the verification channel proves the registration email */
    @JsonIgnore
    @AssertTrue(message = "{validation.register.verify_channel}")
    public boolean isVerifyChannelMatching() {
        if (verify == null || verify.getChannel() == null) {
            return true; // @NotNull reports the missing value; avoid a duplicate error.
        }
        return verify.getChannel() == VerifyChannel.EMAIL;
    }

    /** @return whether the verification target is the email being registered */
    @JsonIgnore
    @AssertTrue(message = "{validation.register.verify_target}")
    public boolean isVerifyTargetMatching() {
        if (verify == null || StringUtil.isBlank(verify.getTarget())) {
            return true; // @NotBlank on VerifyCodeDto reports the missing value.
        }
        if (StringUtil.isBlank(email)) {
            return true; // @NotBlank on email reports the missing value.
        }
        return email.trim().equalsIgnoreCase(verify.getTarget().trim());
    }
}
