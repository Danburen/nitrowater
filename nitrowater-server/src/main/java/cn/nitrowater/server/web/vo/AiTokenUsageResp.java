package cn.nitrowater.server.web.vo;

import cn.nitrowater.server.service.ai.model.usage.AiTokenUsage;

/**
 * Token usage of one AI turn (one SSE {@code done} payload / one stored assistant message).
 *
 * @param inputTokens prompt tokens
 * @param outputTokens completion tokens
 * @param totalTokens input + output
 * @param estimated true when the provider omitted usage and the numbers are character-based estimates
 */
public record AiTokenUsageResp(
        long inputTokens,
        long outputTokens,
        long totalTokens,
        boolean estimated) {

    /**
     * @param usage turn usage
     * @return the wire view
     */
    public static AiTokenUsageResp from(AiTokenUsage usage) {
        return new AiTokenUsageResp(usage.inputTokens(), usage.outputTokens(),
                usage.totalTokens(), usage.estimated());
    }
}
