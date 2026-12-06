package cn.nitrowater.lib.api;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * Standard JSON envelope returned by every NitroWater business service.
 *
 * <p>The {@code code} field carries a {@link ResponseCode} string, <b>not</b> an HTTP status;
 * HTTP status codes only serve transport concerns such as retries or login redirects.</p>
 *
 * @param <T> type of the {@code data} payload
 * @see BaseResponseCode
 */
@Getter
@AllArgsConstructor
public class ApiResponse<T>{
    Boolean success;
    String code;
    String message;
    T data;

    /**
     * Creates a successful response with no payload.
     *
     * @param <T> payload type
     * @return a successful envelope whose {@code data} is {@code null}
     */
    public static <T> ApiResponse<T> success() {
        return new ApiResponse<>(true, "success", "ok", null);
    }

    /**
     * Creates a successful response carrying a payload.
     *
     * @param data payload to return
     * @param <T>  payload type
     * @return a successful envelope
     */
    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(true, "success", "ok", data);
    }

    /**
     * Creates a successful response carrying a payload and a custom message.
     *
     * @param data    payload to return
     * @param message human-readable message
     * @param <T>     payload type
     * @return a successful envelope
     */
    public static <T> ApiResponse<T> success(T data, String message) {
        return new ApiResponse<>(true, "success", message, data);
    }

    /**
     * Creates a failed response.
     *
     * @param code    stable business code, see {@link ResponseCode}
     * @param message human-readable message
     * @param data    optional payload describing the failure (may be {@code null})
     * @param <T>     payload type
     * @return a failed envelope
     */
    public static <T> ApiResponse<T> reject(String code, String message, T data) {
        return new ApiResponse<>(false, code, message, data);
    }

}
