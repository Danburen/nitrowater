package cn.nitrowater.lib.common.exceptions;

import lombok.Getter;
import cn.nitrowater.lib.api.AuthCode;

/**
 * Exception raised when authentication or authorisation fails.
 *
 * <p>The message is the business code itself so that callers can map it to a response code
 * without parsing natural-language text.</p>
 */
@Getter
public class AuthException extends RuntimeException {
    private final String errorCode;
    private final Object[] params;

    /**
     * Creates an exception with the generic {@link AuthCode#AUTHORIZE_ERROR} code.
     */
    public AuthException() {
        super(AuthCode.AUTHORIZE_ERROR.getCode());
        this.errorCode = AuthCode.AUTHORIZE_ERROR.getCode();
        this.params = null;
    }

    /**
     * Creates an exception for the given authentication code.
     *
     * @param code business code describing the failure
     */
    public AuthException(AuthCode code) {
        super(code.getCode());
        this.errorCode = code.getCode();
        this.params = null;
    }

}
