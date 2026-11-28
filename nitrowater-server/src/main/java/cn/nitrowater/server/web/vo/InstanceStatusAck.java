package cn.nitrowater.server.web.vo;

/**
 * Acknowledgement of a status report.
 *
 * @param accepted   whether the report entered the in-memory snapshot
 * @param serverTime server clock, epoch milliseconds
 */
public record InstanceStatusAck(boolean accepted, long serverTime) {
}
