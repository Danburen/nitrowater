package cn.nitrowater.server.ai.agent;

import cn.nitrowater.server.service.ai.ops.AiAdminSettingsService;
import cn.nitrowater.server.service.ai.model.agent.AgentTrace;
import cn.nitrowater.server.service.ai.model.agent.AiAgentService;
import cn.nitrowater.server.service.ai.model.agent.PreparedAgent;
import cn.nitrowater.server.config.ai.AiProperties;
import cn.nitrowater.server.service.ai.agent.AiStreamChunk;
import cn.nitrowater.server.service.ai.model.usage.AiTokenUsage;
import cn.nitrowater.server.service.ai.ops.AiUsageService;
import cn.nitrowater.server.service.ai.model.admin.AiSettings;
import cn.nitrowater.server.service.ai.model.usage.AiUsageTracker;
import cn.nitrowater.server.service.ai.agent.PromptBuilder;
import cn.nitrowater.server.service.ai.memory.AiMemoryService;
import cn.nitrowater.server.service.ai.memory.AiProfileService;
import cn.nitrowater.server.service.ai.rag.DocCorpusRegistry;
import cn.nitrowater.server.service.ai.skill.AgentSkillService;
import cn.nitrowater.server.service.ai.tool.AgentToolRegistry;
import cn.nitrowater.server.service.ai.model.agent.AgentTool;
import cn.nitrowater.server.service.ai.model.agent.RenderPolicy;
import cn.nitrowater.server.service.ai.model.agent.ToolFeature;
import cn.nitrowater.server.service.ai.model.agent.ToolCall;
import cn.nitrowater.server.infra.exception.AiTurnTimeoutException;
import cn.nitrowater.server.infra.enums.ModerationMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.chat.metadata.Usage;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

/**
 * Guards the agent's streaming contract: raw model chunks are forwarded incrementally while the
 * Spring AI {@code ToolCallingAdvisor} only inspects the completed round for tool calls, and the
 * turn enforces its own deadlines, retries and quota wrap-up.
 *
 * <p>Also guards the step protocol: process markers must be one pair per tool invocation (not one
 * pair per round), carry the tool argument, and never mix into the answer text.</p>
 */
class AiAgentServiceStreamTest {

    private final ToolCallingManager toolCallingManager = mock(ToolCallingManager.class);
    private final AiAdminSettingsService settings = mock(AiAdminSettingsService.class);
    private final AiUsageService usage = mock(AiUsageService.class);

    private AiAgentService service;

    @BeforeEach
    void setUp() {
        when(settings.get()).thenReturn(new AiSettings(
                50_000, true, true, true, true, true, true, true, ModerationMode.LOG));
        when(settings.disabledTools()).thenReturn(Set.of());
        when(usage.start(anyLong(), anyInt())).thenReturn(new NoopTracker());
    }

    @Test
    void forwardsEveryModelChunkInsteadOfOneAggregatedDelta() {
        service = service(new ScriptedChatModel(List.of(chunks("你", "好", "！"))));

        List<String> texts = prepare().chunks()
                .map(AiStreamChunk::text)
                .filter(text -> !text.isEmpty())
                .collectList()
                .block();

        assertThat(texts).containsExactly("你", "好", "！");
    }

    @Test
    void executesToolRoundThenStreamsTheAnswer() {
        AssistantMessage toolCallMessage = callMessage("searchDocs", "{\"query\":\"NitroWater\"}");
        when(toolCallingManager.executeToolCalls(any(Prompt.class), any(ChatResponse.class)))
                .thenAnswer(invocation -> new StubToolResult(List.of(
                        new SystemMessage("system"),
                        new UserMessage("你好"),
                        toolCallMessage,
                        new AssistantMessage("这里才是最终回答"))));

        service = service(new ScriptedChatModel(List.of(
                Flux.just(new ChatResponse(List.of(new Generation(toolCallMessage)))),
                chunks("这里才是", "最终回答"))));

        List<String> texts = prepare().chunks()
                .map(AiStreamChunk::text)
                .filter(text -> !text.isEmpty())
                .collectList()
                .block();

        assertThat(texts).containsExactly("这里才是", "最终回答");
        verify(toolCallingManager).executeToolCalls(any(Prompt.class), any(ChatResponse.class));
    }

    /**
     * The provider can fail before a single token is out. That attempt is invisible to the client,
     * so it is retried instead of becoming a failed turn.
     */
    @Test
    void retriesTheRoundWhenTheProviderFailsBeforeTheFirstToken() {
        service = service(new ScriptedChatModel(List.of(
                Flux.error(new RuntimeException("503 Service Unavailable")),
                chunks("好"))), 1, 1L);

        List<String> texts = prepare().chunks()
                .map(AiStreamChunk::text)
                .filter(text -> !text.isEmpty())
                .collectList()
                .block();

        assertThat(texts).containsExactly("好");
    }

    /**
     * Replaying a stream that already reached the client would duplicate the visible answer, so a
     * failure after the first delta has to surface instead of being retried.
     */
    @Test
    void doesNotRetryOnceATokenReachedTheClient() {
        ScriptedChatModel model = new ScriptedChatModel(List.of(
                Flux.concat(chunks("你"), Flux.<ChatResponse>error(
                        new RuntimeException("connection reset")))));
        service = service(model, 1, 1L);

        assertThatThrownBy(() -> prepare().chunks().blockLast())
                .hasMessageContaining("connection reset");
        assertThat(model.calls())
                .as("no second attempt after the first token was published")
                .isEqualTo(1);
    }

    /**
     * Below the daily-budget floor no tool batch starts: the turn still answers, from what the tools
     * already returned, instead of spending the rest of the day on a round nobody can afford.
     */
    @Test
    void wrapsUpInsteadOfCallingToolsWhenTheDailyBudgetIsNearlySpent() {
        when(usage.start(anyLong(), anyInt())).thenReturn(new NoopTracker(1_000L));
        AssistantMessage toolCallMessage = callMessage("searchDocs", "{\"query\":\"NitroWater\"}");
        stubToolExecution(toolCallMessage);
        ScriptedChatModel model = new ScriptedChatModel(List.of(
                Flux.just(new ChatResponse(List.of(new Generation(toolCallMessage)))),
                chunks("先给出已有结论")));
        service = service(model, searchDocsCallback(), 0, 150_000L, RenderPolicy.FULL, 10_000L);

        List<String> texts = prepare().chunks()
                .map(AiStreamChunk::text)
                .filter(text -> !text.isEmpty())
                .collectList()
                .block();

        assertThat(texts).containsExactly("先给出已有结论");
        verify(toolCallingManager, never()).executeToolCalls(any(Prompt.class), any(ChatResponse.class));
        assertThat(model.lastPrompt().getInstructions())
                .as("the final round must be told to answer instead of asking for another tool")
                .anyMatch(message -> message.getText().contains("额度即将用完"));
    }

    /**
     * One marker pair per invocation, not per round: the round boundary markers are {@code
     * thinking}, everything tool-shaped comes from the instrumented callback.
     */
    @Test
    void emitsOneStepPairPerToolInvocation() {
        AssistantMessage toolCallMessage = callMessage("searchDocs", "{\"query\":\"NitroWater\"}");
        stubToolExecution(toolCallMessage);
        service = service(new ScriptedChatModel(List.of(
                Flux.just(new ChatResponse(List.of(new Generation(toolCallMessage)))),
                chunks("最终回答"))));

        List<AiStreamChunk.Step> steps = prepare().chunks()
                .filter(chunk -> chunk.step() != null)
                .map(AiStreamChunk::step)
                .collectList()
                .block();

        assertThat(steps).extracting(AiStreamChunk.Step::phase)
                .containsExactly("thinking", "tool_start", "tool_end", "thinking");
        AiStreamChunk.Step start = steps.get(1);
        assertThat(start.tool()).isEqualTo("searchDocs");
        assertThat(start.argument()).isEqualTo("NitroWater");
        assertThat(start.callId()).isNotBlank();
        AiStreamChunk.Step end = steps.get(2);
        assertThat(end.callId()).isEqualTo(start.callId());
        assertThat(end.status()).isEqualTo("tool.ok");
        assertThat(end.ok()).isTrue();
        assertThat(end.resultCount()).isNotNull();
        assertThat(end.durationMs()).isNotNull();
    }

    /** Two calls in one round must read as two sequential cards, not one batch. */
    @Test
    void keepsTwoToolCallsInOneRoundSeparate() {
        AssistantMessage first = callMessage("searchDocs", "{\"query\":\"one\"}");
        AssistantMessage second = callMessage("searchDocs", "{\"query\":\"two\"}");
        AssistantMessage round = AssistantMessage.builder()
                .toolCalls(concat(first.getToolCalls(), second.getToolCalls()))
                .build();
        stubToolExecution(round);
        service = service(new ScriptedChatModel(List.of(
                Flux.just(new ChatResponse(List.of(new Generation(round)))),
                chunks("最终回答"))));

        List<String> steps = prepare().chunks()
                .filter(chunk -> chunk.step() != null)
                .map(chunk -> chunk.step().phase() + ":" + chunk.step().argument())
                .collectList()
                .block();

        assertThat(steps).containsExactly(
                "thinking:null",
                "tool_start:one", "tool_end:null",
                "tool_start:two", "tool_end:null",
                "thinking:null");
    }

    /**
     * The tool deadline must end the wait, not the turn: the model receives a retryable result and
     * the card closes as {@code tool.timeout} instead of hanging.
     */
    @Test
    void reportsAToolDeadlineAsARetryableResult() {
        AssistantMessage toolCallMessage = callMessage("searchDocs", "{\"query\":\"slow\"}");
        stubToolExecution(toolCallMessage);
        service = service(new ScriptedChatModel(List.of(
                Flux.just(new ChatResponse(List.of(new Generation(toolCallMessage)))),
                chunks("暂时取不到"))), callback("searchDocs", "{\"count\":2}", 1_000L), 100, 150_000L);

        PreparedAgent prepared = prepare();
        List<AiStreamChunk.Step> steps = prepared.chunks()
                .filter(chunk -> chunk.step() != null)
                .map(AiStreamChunk::step)
                .collectList()
                .block();

        AiStreamChunk.Step end = steps.stream()
                .filter(step -> "tool_end".equals(step.phase()))
                .findFirst()
                .orElseThrow();
        assertThat(end.status()).isEqualTo("tool.timeout");
        assertThat(end.ok()).isFalse();
        assertThat(prepared.trace().calls())
                .as("the model must receive the timeout as a recorded result, not an exception")
                .extracting(ToolCall::status)
                .containsExactly("tool.timeout");
    }

    @Test
    void abortsTheTurnWhenTheWallClockBudgetIsSpent() {
        service = service(new ScriptedChatModel(List.of(Flux.never())), 50L);

        assertThatThrownBy(() -> prepare().chunks().collectList().block())
                .as("a stalled model round must end the turn instead of holding the stream open")
                .isInstanceOf(AiTurnTimeoutException.class)
                .hasMessageContaining("50 毫秒");
    }

    @Test
    void keepsModelOptionsAndToolCallbacksInTheRequestBody() {
        ScriptedChatModel chatModel = new ScriptedChatModel(List.of(chunks("好")));
        service = service(chatModel);

        prepare().chunks().blockLast();

        Prompt sent = chatModel.lastPrompt();
        assertThat(sent).isNotNull();
        assertThat(sent.getOptions().getModel())
                .as("mutate() must keep the provider model, otherwise the request has no model")
                .isEqualTo("test-model");
        assertThat(sent.getOptions()).isInstanceOf(ToolCallingChatOptions.class);
        ToolCallingChatOptions options = (ToolCallingChatOptions) sent.getOptions();
        assertThat(options.getToolCallbacks()).hasSize(1);
        assertThat(options.getToolContext()).containsKey(AgentTrace.CONTEXT_KEY);
    }

    /**
     * The render policy travels with the step markers, so the client can draw a compact chip
     * instead of a full card without a second lookup table.
     */
    @Test
    void marksACompactToolCallForTheClient() {
        AssistantMessage round = callMessage("calculate", "{\"expression\":\"0.1 + 0.2\"}");
        stubToolExecution(round);
        service = service(new ScriptedChatModel(List.of(
                Flux.just(new ChatResponse(List.of(new Generation(round)))),
                chunks("0.3"))), recording("calculate", 1), 0, 150_000L, RenderPolicy.COMPACT);

        PreparedAgent prepared = prepare();
        List<AiStreamChunk.Step> steps = prepared.chunks()
                .filter(chunk -> chunk.step() != null)
                .map(AiStreamChunk::step)
                .collectList()
                .block();

        assertThat(steps).filteredOn(step -> step.tool() != null)
                .extracting(AiStreamChunk.Step::render)
                .containsOnly(RenderPolicy.COMPACT);
        assertThat(prepared.trace().calls())
                .as("the persisted row must carry the same policy as the live marker")
                .extracting(ToolCall::render)
                .containsExactly(RenderPolicy.COMPACT);
    }

    /**
     * EXCLUDED hides the call from the live timeline only: it must still be recorded, otherwise the
     * reloaded transcript, the admin statistics and the eval harness would disagree with reality.
     */
    @Test
    void keepsAnExcludedCallOnTheTraceButOffTheStream() {
        AssistantMessage round = callMessage("calculate", "{\"expression\":\"2 * 3\"}");
        stubToolExecution(round);
        service = service(new ScriptedChatModel(List.of(
                Flux.just(new ChatResponse(List.of(new Generation(round)))),
                chunks("6"))), recording("calculate", 1), 0, 150_000L, RenderPolicy.EXCLUDED);

        PreparedAgent prepared = prepare();
        List<String> steps = prepared.chunks()
                .filter(chunk -> chunk.step() != null)
                .map(chunk -> chunk.step().phase())
                .collectList()
                .block();

        assertThat(steps).containsExactly("thinking", "thinking");
        assertThat(prepared.trace().calls()).hasSize(1);
        assertThat(prepared.trace().calls().get(0).render()).isEqualTo(RenderPolicy.EXCLUDED);
    }

    private PreparedAgent prepare() {
        return service.prepare("你好", List.of(), List.of(), false, 7L, null);
    }

    /**
     * Makes the stubbed manager actually invoke the callbacks carried by the prompt, which is what
     * publishes the per-call step markers in production.
     */
    private void stubToolExecution(AssistantMessage round) {
        when(toolCallingManager.executeToolCalls(any(Prompt.class), any(ChatResponse.class)))
                .thenAnswer(invocation -> {
                    Prompt prompt = invocation.getArgument(0);
                    ToolCallingChatOptions options = (ToolCallingChatOptions) prompt.getOptions();
                    for (AssistantMessage.ToolCall call : round.getToolCalls()) {
                        for (ToolCallback callback : options.getToolCallbacks()) {
                            if (callback.getToolDefinition().name().equals(call.name())) {
                                callback.call(call.arguments(),
                                        new ToolContext(options.getToolContext()));
                            }
                        }
                    }
                    return new StubToolResult(List.of(
                            new SystemMessage("system"),
                            new UserMessage("你好"),
                            round,
                            new AssistantMessage("最终回答")));
                });
    }

    private AiAgentService service(ChatModel chatModel) {
        return service(chatModel, searchDocsCallback(), 0, 150_000L);
    }

    private AiAgentService service(ChatModel chatModel, long turnTimeoutMs) {
        return service(chatModel, searchDocsCallback(), 0, turnTimeoutMs);
    }

    private AiAgentService service(ChatModel chatModel, ToolCallback callback, int toolTimeoutMs,
            long turnTimeoutMs) {
        return service(chatModel, callback, toolTimeoutMs, turnTimeoutMs, RenderPolicy.FULL);
    }

    private AiAgentService service(ChatModel chatModel, ToolCallback callback, int toolTimeoutMs,
            long turnTimeoutMs, RenderPolicy render) {
        return service(chatModel, callback, toolTimeoutMs, turnTimeoutMs, render, 10_000L);
    }

    private AiAgentService service(ChatModel chatModel, ToolCallback callback, int toolTimeoutMs,
            long turnTimeoutMs, RenderPolicy render, long quotaFloorTokens) {
        return service(chatModel, callback, toolTimeoutMs, turnTimeoutMs, render, quotaFloorTokens,
                0, 400L);
    }

    /**
     * @param retryAttempts extra provider attempts for a round that failed before its first token
     * @param retryBackoffMs pause between those attempts
     */
    private AiAgentService service(ChatModel chatModel, ToolCallback callback, int toolTimeoutMs,
            long turnTimeoutMs, RenderPolicy render, long quotaFloorTokens, int retryAttempts,
            long retryBackoffMs) {
        AgentToolRegistry tools = mock(AgentToolRegistry.class);
        when(tools.forTurn(any(AiSettings.class), anySet(), anyBoolean()))
                .thenReturn(List.of(new AgentTool(callback, ToolFeature.DOCS, false, () -> true,
                        toolTimeoutMs, render)));
        AgentSkillService skills = mock(AgentSkillService.class);
        when(skills.catalog(any(AiSettings.class))).thenReturn(List.of());
        when(skills.resolveSelected(any(), any(AiSettings.class))).thenReturn(List.of());        AiProfileService profiles = mock(AiProfileService.class);
        when(profiles.promptBlock(anyLong())).thenReturn(null);
        AiMemoryService memories = mock(AiMemoryService.class);
        when(memories.recall(anyLong(), any(), anyInt())).thenReturn(List.of());
        return new AiAgentService(chatModel, toolCallingManager, tools,
                skills, properties(), new PromptBuilder(), mock(DocCorpusRegistry.class), settings,
                usage, profiles,
                memories, 10, turnTimeoutMs, retryAttempts, retryBackoffMs, quotaFloorTokens,
                "Asia/Shanghai", false);
    }

    private AiAgentService service(ChatModel chatModel, int retryAttempts, long retryBackoffMs) {
        return service(chatModel, searchDocsCallback(), 0, 150_000L, RenderPolicy.FULL, 10_000L,
                retryAttempts, retryBackoffMs);
    }

    private static ToolCallback searchDocsCallback() {
        return callback("searchDocs", "{\"count\":2}", 0L);
    }

    /**
     * A tool that records its own call, so a test can assert the policy the trace picked up.
     *
     * @param name    tool name
     * @param results result count to record
     * @return a callback that reads the trace from the tool context and records one call
     */
    private static ToolCallback recording(String name, int results) {
        return new ToolCallback() {
            @Override
            public org.springframework.ai.tool.definition.ToolDefinition getToolDefinition() {
                return org.springframework.ai.tool.definition.DefaultToolDefinition.builder()
                        .name(name)
                        .description("records one call")
                        .inputSchema("{\"type\":\"object\"}")
                        .build();
            }

            @Override
            public String call(String toolInput) {
                return call(toolInput, null);
            }

            @Override
            public String call(String toolInput, ToolContext toolContext) {
                if (toolContext != null
                        && toolContext.getContext().get(AgentTrace.CONTEXT_KEY)
                        instanceof AgentTrace trace) {
                    trace.recordTool(name, toolInput, results);
                }
                return "{\"ok\":true}";
            }
        };
    }

    /**
     * @param name      tool name
     * @param answer    JSON the tool returns
     * @param delayMs   how long the tool blocks before answering
     * @return a callback with the given behaviour
     */
    private static ToolCallback callback(String name, String answer, long delayMs) {
        return new ToolCallback() {
            @Override
            public org.springframework.ai.tool.definition.ToolDefinition getToolDefinition() {
                return org.springframework.ai.tool.definition.DefaultToolDefinition.builder()
                        .name(name)
                        .description("search the local documentation")
                        .inputSchema("{\"type\":\"object\"}")
                        .build();
            }

            @Override
            public String call(String toolInput) {
                if (delayMs > 0) {
                    try {
                        Thread.sleep(delayMs);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }
                return answer;
            }
        };
    }

    private static AssistantMessage callMessage(String tool, String arguments) {
        return AssistantMessage.builder()
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-" + tool, "function", tool,
                        arguments)))
                .build();
    }

    private static List<AssistantMessage.ToolCall> concat(List<AssistantMessage.ToolCall> first,
            List<AssistantMessage.ToolCall> second) {
        List<AssistantMessage.ToolCall> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    private static Flux<ChatResponse> chunks(String... texts) {
        return Flux.fromArray(texts)
                .map(text -> new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
    }

    private static AiProperties properties() {
        return new AiProperties(true, 500, 100, 40, 6, 0.35, 2000, 4, false, 20,
                "");
    }

    /** Emits one canned script per model round, so a tool round can be followed by an answer. */
    private static final class ScriptedChatModel implements ChatModel {

        private final List<Flux<ChatResponse>> rounds;
        private final AtomicReference<Prompt> lastPrompt = new AtomicReference<>();
        private int index;

        private ScriptedChatModel(List<Flux<ChatResponse>> rounds) {
            this.rounds = new ArrayList<>(rounds);
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            throw new UnsupportedOperationException("streaming path only");
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            lastPrompt.set(prompt);
            int current = Math.min(index, rounds.size() - 1);
            index++;
            return rounds.get(current);
        }

        private Prompt lastPrompt() {
            return lastPrompt.get();
        }

        /** @return how many times the round script was requested (a retry asks again) */
        private int calls() {
            return index;
        }

        @Override
        public ChatOptions getOptions() {
            return ToolCallingChatOptions.builder().model("test-model").build();
        }
    }

    private static final class StubToolResult implements ToolExecutionResult {

        private final List<Message> history;

        private StubToolResult(List<Message> history) {
            this.history = history;
        }

        @Override
        public List<Message> conversationHistory() {
            return history;
        }
    }

    /** No-op accounting: this test only cares about delta shape, with an optional quota reading. */
    private static final class NoopTracker implements AiUsageTracker {

        private final long remaining;

        private NoopTracker() {
            this(Long.MAX_VALUE);
        }

        private NoopTracker(long remaining) {
            this.remaining = remaining;
        }

        @Override
        public void record(Usage usage) {
        }

        @Override
        public void append(String text) {
        }

        @Override
        public AiTokenUsage finish() {
            return new AiTokenUsage(0, 0, false);
        }

        @Override
        public long remainingTokens() {
            return remaining;
        }
    }
}
