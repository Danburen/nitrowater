package cn.nitrowater.server.service.ai.model.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallDecisions;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.ArrayList;
import java.util.List;

/**
 * Guards the tool batch Spring AI is about to execute.
 *
 * <p>{@code ToolCallingAdvisor} executes every batch it sees. NitroWater needs two application
 * rules between a model reply and that batch: a round cap and a quota floor. When either is hit,
 * this manager returns a synthetic conversation without executing the tools, so the advisor starts
 * one final model round with tools disabled and the model answers from what it already has.</p>
 *
 * <p>It is a decorator rather than a replacement: resolving and executing still belong to the
 * auto-configured {@link ToolCallingManager}, including the configured per-tool and per-turn tool
 * call limits.</p>
 */
final class ToolExecutionGuard implements ToolCallingManager {

    private static final Logger log = LoggerFactory.getLogger(ToolExecutionGuard.class);

    private final ToolCallingManager delegate;
    private final AgentTurnControl control;
    private final String quotaWrapUp;

    /**
     * @param delegate     Spring AI manager that actually runs the calls
     * @param control      per-turn state
     * @param quotaWrapUp  user message appended when the daily budget is nearly spent
     */
    ToolExecutionGuard(ToolCallingManager delegate, AgentTurnControl control, String quotaWrapUp) {
        this.delegate = delegate;
        this.control = control;
        this.quotaWrapUp = quotaWrapUp;
    }

    @Override
    public List<ToolDefinition> resolveToolDefinitions(ToolCallingChatOptions options) {
        return this.delegate.resolveToolDefinitions(options);
    }

    @Override
    public ToolExecutionResult executeToolCalls(Prompt prompt, ChatResponse chatResponse) {
        ToolExecutionResult stop = stopIfNeeded(prompt);
        return stop != null ? stop : this.delegate.executeToolCalls(prompt, chatResponse);
    }

    @Override
    public ToolExecutionResult executeToolCalls(Prompt prompt, ChatResponse chatResponse,
            ToolCallDecisions decisions) {
        ToolExecutionResult stop = stopIfNeeded(prompt);
        return stop != null ? stop : this.delegate.executeToolCalls(prompt, chatResponse, decisions);
    }

    /**
     * Applies the round cap and the quota floor before a batch is delegated.
     *
     * @param prompt prompt carrying the conversation before the tool-call reply
     * @return a synthetic history that makes the model wrap up, or {@code null} to execute the
     *         batch
     */
    private ToolExecutionResult stopIfNeeded(Prompt prompt) {
        this.control.requireActive();
        if (this.control.roundCapReached()) {
            // The model still asked for a tool after the cap: keep the answer but stop offering
            // tools, matching the loop condition of the previous hand-written implementation.
            this.control.disableTools();
            return skip(prompt.getInstructions());
        }
        if (this.control.quotaExhausted()) {
            log.info("Daily token budget nearly spent: ending the turn without further tools");
            this.control.disableTools();
            return skip(withWrapUp(prompt.getInstructions()));
        }
        // Checked before the batch: a tool call started with no budget left would only overshoot
        // the whole-turn limit by its own deadline.
        this.control.requireBudget();
        return null;
    }

    private static ToolExecutionResult skip(List<Message> history) {
        return ToolExecutionResult.builder()
                .conversationHistory(history)
                .returnDirect(false)
                .build();
    }

    /**
     * @param instructions conversation before the tool-call reply
     * @return the same messages plus the wrap-up instruction
     */
    private List<Message> withWrapUp(List<Message> instructions) {
        List<Message> messages = new ArrayList<>(instructions.size() + 1);
        messages.addAll(instructions);
        messages.add(new UserMessage(this.quotaWrapUp));
        return messages;
    }
}
