package cn.nitrowater.server.service.instance;

import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.entity.InstanceRegistry;

/**
 * Identity of one remote machine inside a key: the {@code (key_id, instance_id)} pair.
 *
 * <p>The key fixes the owner; the V-generated UUID fixes the machine. This pair is the key of every
 * in-memory map in {@link InstanceSessionRegistry} and never becomes a database foreign key.</p>
 *
 * @param keyId      stable credential kid
 * @param instanceId V-generated UUID
 */
public record InstanceKey(String keyId, String instanceId) {

    /**
     * @param credential authenticated credential
     * @param instanceId V-generated UUID
     * @return the identity pair
     */
    public static InstanceKey of(InstanceCredential credential, String instanceId) {
        return new InstanceKey(credential.getKeyId(), instanceId);
    }

    /**
     * @param row persisted registry row
     * @return the identity pair
     */
    public static InstanceKey of(InstanceRegistry row) {
        return new InstanceKey(row.getKeyId(), row.getInstanceId());
    }

    /** @return a flat form suitable for map keys and log messages */
    public String value() {
        return keyId + ":" + instanceId;
    }
}
