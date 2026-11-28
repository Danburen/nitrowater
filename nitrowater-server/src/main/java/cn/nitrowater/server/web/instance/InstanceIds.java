package cn.nitrowater.server.web.instance;

import cn.nitrowater.server.infra.exception.InstanceException;

import java.util.regex.Pattern;

/** Validation shared by the instance endpoints that take an id as a query parameter. */
public final class InstanceIds {

    private static final Pattern UUID_PATTERN =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private InstanceIds() {
    }

    /**
     * @param instanceId V-generated UUID
     * @return the trimmed id
     * @throws InstanceException when the id is not a UUID
     */
    public static String requireValid(String instanceId) {
        if (instanceId == null || !UUID_PATTERN.matcher(instanceId.trim()).matches()) {
            throw InstanceException.badProtocol("instanceId must be a UUID");
        }
        return instanceId.trim();
    }
}
