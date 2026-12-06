package cn.nitrowater.lib.api;

import lombok.Getter;

/**
 * Authentication-specific response codes.
 *
 * <p>Kept separate from {@link BaseResponseCode} so the login surface can map its own failures
 * without depending on general business codes.</p>
 */
@Getter
public enum AuthCode implements ResponseCode {
    /** Authorisation failed for a reason not covered by a more specific code. */
    AUTHORIZE_ERROR("auth.error"),
    /** The access token has passed its expiry. */
    TOKEN_EXPIRED("auth.token_expired"),
    /** The access token is malformed or has an invalid signature. */
    TOKEN_INVALID("auth.token_invalid"),
    /** The request did not carry an access token. */
    TOKEN_MISSING("auth.token_missing"),
    /** No account matches the supplied identifier. */
    USER_NOT_FOUND("user.not_found"),
    /** The session must be re-established before the operation can continue. */
    REAUTHORIZATION_REQUIRED("auth.reauthorization.required"),
    /** The captcha answer did not match the issued challenge. */
    CAPTCHA_INVALID("auth.captcha.incorrect"),
    /** The username or password is incorrect. */
    USERNAME_OR_PASSWORD_INCORRECT("auth.credentials_incorrect"),
    /** The verification target (email, phone, ...) is not supported by this deployment. */
    VERIFY_TARGET_UNSUPPORTED("auth.target.unsupported"),
    /** The verification scene is unknown or not allowed. */
    INVALID_VERIFY_SCENE("auth.invalid.scene"),
    /** A mailbox was supplied without its proof, so the account must not be created yet. */
    EMAIL_VERIFY_REQUIRED("auth.email_verify_required"),
    /** The account exists but is suspended or deactivated; credentials alone are not enough. */
    ACCOUNT_DISABLED("auth.account_disabled"),;


    private final String code;

    AuthCode(String code) {
        this.code = code;
    }

    @Override
    public ResponseCode toNoArgsResponse() {
        return null;
    }

}
