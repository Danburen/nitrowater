package cn.nitrowater.server.infra.repository;

import java.time.Instant;

/**
 * Aggregate projection for the admin active-user report: one owner and the instances that reported
 * during the selected window. Wire views add the mirrored display identity in the service layer.
 */
public interface InstanceActiveUserView {

    /** @return logical account uid */
    Long getUid();

    /** @return number of live instances that reported in the window */
    long getInstanceCount();

    /** @return most recent heartbeat in the window */
    Instant getLastSeenAt();
}
