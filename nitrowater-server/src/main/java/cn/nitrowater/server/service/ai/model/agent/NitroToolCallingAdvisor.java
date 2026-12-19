package cn.nitrowater.server.service.ai.model.agent;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;

import java.util.List;

/**
 * NitroWater's extension of Spring AI's tool-calling loop.
 *
 * <p>Spring AI owns the loop, the tool batch execution, {@code returnDirect} and the accumulated
 * usage. This subclass only adds the per-turn boundaries the product needs: a deadline, a round
 * cap, quota wrap-up and the live {@code thinking} marker between rounds.</p>
 *
 * <p>The eligibility checker also stops the loop after the guard disabled tools. Without it, a
 * model that hallucinated one more tool call after the wrap-up round would keep the advisor
 * recursing even though no callbacks were advertised.</p>
 */
final class NitroToolCallingAdvisor extends ToolCallingAdvisor {

    private final AgentTurnControl control;

    /**
     * @param toolCallingManager manager that executes the batches
     * @param control            per-turn state shared with the resilience advisor
     */
    NitroToolCallingAdvisor(ToolCallingManager toolCallingManager, AgentTurnControl control) {
        super(toolCallingManager,
                response -> control.toolsAllowed()
                        && DEFAULT_TOOL_EXECUTION_ELIGIBILITY_CHECKER.isToolCallResponse(response),
                ToolCallingAdvisor.DEFAULT_ORDER, true);
        this.control = control;
    }

    @Override
    protected ChatClientRequest doBeforeCall(ChatClientRequest chatClientRequest,
            CallAdvisorChain callAdvisorChain) {
        return beforeRound(chatClientRequest);
    }

    @Override
    protected ChatClientRequest doBeforeStream(ChatClientRequest chatClientRequest,
            StreamAdvisorChain streamAdvisorChain) {
        return beforeRound(chatClientRequest);
    }

    @Override
    protected ChatClientResponse doAfterCall(ChatClientResponse chatClientResponse,
            CallAdvisorChain callAdvisorChain) {
        this.control.afterRound(chatClientResponse.chatResponse());
        return chatClientResponse;
    }

    @Override
    protected ChatClientResponse doAfterStream(ChatClientResponse chatClientResponse,
            StreamAdvisorChain streamAdvisorChain) {
        this.control.afterRound(chatClientResponse.chatResponse());
        return chatClientResponse;
    }

    /**
     * Applies the turn boundary and removes the tool callbacks once the turn has to wrap up.
     *
     * @param request request of the round about to start
     * @return the request, possibly without tools
     */
    private ChatClientRequest beforeRound(ChatClientRequest request) {
        this.control.beforeRound();
        return this.control.toolsAllowed() ? request : withoutTools(request);
    }

    /**
     * @param request request whose options carry the advertised tools
     * @return the same request with no tool callbacks
     */
    private static ChatClientRequest withoutTools(ChatClientRequest request) {
        ChatOptions options = request.prompt().getOptions();
        if (!(options instanceof ToolCallingChatOptions toolOptions)) {
            return request;
        }
        ChatOptions noTools = toolOptions.mutate().toolCallbacks(List.of()).build();
        return request.mutate()
                .prompt(new Prompt(request.prompt().getInstructions(), noTools))
                .build();
    }
}
