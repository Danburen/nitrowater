package cn.nitrowater.lib.api;

/**
 * Contract shared by every business response code.
 *
 * <p>Codes are stable strings (for example {@code "system.not_found"}) that form the vocabulary
 * of the API; HTTP status codes are handled separately and never act as business branches.</p>
 */
public interface ResponseCode {

    /**
     * Returns {@code code} when it already is a usable HTTP status, otherwise derives one by
     * dividing it by 100.
     *
     * @param code code to normalise
     * @return the normalised HTTP status
     */
    static int toHttpStatus(int code) {
        return (code >= 200 && code <= 600) ? code : code / 100;
    }

    /**
     * Returns the variant of this code that carries no message arguments, which is the shape
     * persisted and sent over the wire.
     *
     * @return the argument-free variant, or {@code null} when the code never takes arguments
     */
    ResponseCode toNoArgsResponse();

    /**
     * Returns the stable wire code.
     *
     * @return dot-separated code such as {@code "auth.token_expired"}
     */
    String getCode();
}
