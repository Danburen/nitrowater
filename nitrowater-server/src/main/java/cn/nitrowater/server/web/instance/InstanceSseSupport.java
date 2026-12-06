package cn.nitrowater.server.web.instance;

/** Small helpers shared by the two instance SSE controllers (V command stream and browser stream). */
public final class InstanceSseSupport {

    /** BFF's async request timeout is 180s; emitters close at 150s and clients reconnect. */
    public static final long EMITTER_TIMEOUT_MS = 150_000L;

    private InstanceSseSupport() {
    }

    /**
     * @param value {@code Last-Event-ID} header, possibly {@code null}
     * @return the parsed id, or {@code -1} when absent / malformed
     */
    public static long lastEventId(String value) {
        if (value == null || value.isBlank()) {
            return -1L;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return -1L;
        }
    }
}
