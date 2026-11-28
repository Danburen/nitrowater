package cn.nitrowater.server.infra.enums;

import lombok.Getter;

import java.util.Locale;

/**
 * Lifecycle of a VeloChatX instance api-key. Persisted as {@code tinyint UNSIGNED}.
 *
 * <p>{@code ROTATED} is a grace state kept after a key rotation: the old key may still report
 * telemetry but is refused for command execution. Codes are append-only.</p>
 */
@Getter
public enum InstanceCredentialStatus {
    ACTIVE(0),
    ROTATED(1),
    REVOKED(2);

    private final short value;

    InstanceCredentialStatus(int value) {
        this.value = (short) value;
    }

    /**
     * @param value persisted tinyint value
     * @return the matching status
     * @throws IllegalArgumentException when the value is unknown
     */
    public static InstanceCredentialStatus fromValue(int value) {
        for (InstanceCredentialStatus status : values()) {
            if (status.value == value) {
                return status;
            }
        }
        throw new IllegalArgumentException("Unknown InstanceCredentialStatus value: " + value);
    }

    /**
     * Parses a user-supplied filter, tolerating case and surrounding whitespace.
     *
     * @param value filter text, or {@code null} / blank for no constraint
     * @return the matching status, or {@code null} when the filter is absent
     * @throws IllegalArgumentException when the text names no known status
     */
    public static InstanceCredentialStatus parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return valueOf(value.trim().toUpperCase(Locale.ROOT));
    }
}
