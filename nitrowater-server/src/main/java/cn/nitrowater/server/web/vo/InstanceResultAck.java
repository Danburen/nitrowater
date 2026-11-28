package cn.nitrowater.server.web.vo;

/**
 * Acknowledgement of a command result.
 *
 * @param accepted  whether the result was accepted
 * @param commandId command id echoed back for idempotent retries
 */
public record InstanceResultAck(boolean accepted, String commandId) {
}
