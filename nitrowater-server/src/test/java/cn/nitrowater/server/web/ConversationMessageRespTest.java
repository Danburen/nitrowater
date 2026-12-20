package cn.nitrowater.server.web;

import cn.nitrowater.server.infra.entity.AiMessage;
import cn.nitrowater.server.infra.enums.MessageRole;
import cn.nitrowater.server.web.vo.ConversationMessageResp;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ConversationMessageRespTest {

    @Test
    void exposesPersistedUsageOnAssistantRows() {
        AiMessage message = message(MessageRole.ASSISTANT, 120L, 45L, true);

        ConversationMessageResp resp = ConversationMessageResp.from(message);

        assertThat(resp.usage()).isNotNull();
        assertThat(resp.usage().inputTokens()).isEqualTo(120L);
        assertThat(resp.usage().outputTokens()).isEqualTo(45L);
        assertThat(resp.usage().totalTokens()).isEqualTo(165L);
        assertThat(resp.usage().estimated()).isTrue();
    }

    @Test
    void omitsUsageWhenLegacyRowHasNoTokenCounts() {
        AiMessage message = message(MessageRole.ASSISTANT, 0L, 0L, false);

        assertThat(ConversationMessageResp.from(message).usage()).isNull();
    }

    private static AiMessage message(MessageRole role, long inputTokens, long outputTokens,
            boolean estimated) {
        AiMessage message = new AiMessage();
        message.setUuid("msg-1");
        message.setSeq(2);
        message.setRole(role);
        message.setContent("answer");
        message.setTokens((int) outputTokens);
        message.setInputTokens(inputTokens);
        message.setOutputTokens(outputTokens);
        message.setUsageEstimated(estimated);
        message.setModerated(false);
        message.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        return message;
    }
}
