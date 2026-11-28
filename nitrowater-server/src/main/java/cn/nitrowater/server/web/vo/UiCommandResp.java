package cn.nitrowater.server.web.vo;

/**
 * Result of an accepted command dispatch (HTTP 202).
 *
 * @param commandId id echoed by V on result submission and used on the UI SSE stream
 */
public record UiCommandResp(String commandId) {
}
