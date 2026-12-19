package cn.nitrowater.server.service.ai.model.agent;

import cn.nitrowater.server.service.ai.agent.*;
import cn.nitrowater.server.service.ai.ops.AiAdminSettingsService;
import cn.nitrowater.server.config.ai.AiProperties;
import cn.nitrowater.server.service.ai.model.usage.AiTokenUsageMeter;
import cn.nitrowater.server.service.ai.ops.AiUsageService;
import cn.nitrowater.server.service.ai.model.usage.AiUsageTracker;
import cn.nitrowater.server.service.ai.memory.AiMemoryService;
import cn.nitrowater.server.service.ai.memory.AiProfileService;
import cn.nitrowater.server.service.ai.rag.DocCorpusRegistry;
import cn.nitrowater.server.service.ai.model.admin.AiSettings;
import cn.nitrowater.server.service.ai.model.memory.MemoryView;
import cn.nitrowater.server.service.ai.model.skill.Skill;
import cn.nitrowater.server.service.ai.skill.AgentSkillService;
import cn.nitrowater.server.service.ai.tool.AgentToolRegistry;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * NitroBot's general agent.
 *
 * <p>The tool-calling loop is Spring AI's: a shared {@link ChatClient} drives a per-turn
 * {@link NitroToolCallingAdvisor}, which owns round iteration, tool batch execution, usage
 * accumulation and {@code returnDirect}. The subclass only adds NitroWater's product boundaries:
 * the per-turn deadline, the round cap, quota wrap-up and the live {@code thinking} marker between
 * rounds. {@link ToolExecutionGuard} sits between that loop and the auto-configured
 * {@link ToolCallingManager} so a quota or round-cap decision skips the batch and asks the model to
 * wrap up, while the manager still enforces its configured per-tool and per-turn call limits.</p>
 *
 * <p>One turn owns exactly one {@link AgentRun}. Answer tokens, round boundaries and tool
 * invocations all publish into it, so the transport forwards one ordered stream and the browser can
 * render process (steps) and answer (text) as separate pieces of UI.</p>
 *
 * <p>{@link AgentTrace} is carried through the tool context and is complete once the stream
 * finishes.</p>
 */
@Service
public class AiAgentService {

    private static final Logger log = LoggerFactory.getLogger(AiAgentService.class);

    /**
     * Logs each logical model round between the tool loop ({@code DEFAULT_ORDER}) and the
     * per-round resilience advisor ({@code DEFAULT_ORDER + 10}).
     */
    private static final int DEBUG_LOG_ADVISOR_ORDER = ToolCallingAdvisor.DEFAULT_ORDER + 5;

    /**
     * Injected as a user message when the daily budget is nearly spent.
     *
     * <p>It replaces the tool call the model was about to make instead of aborting the turn: the
     * answer the user already paid for still arrives, and the model says what it could not verify.</p>
     */
    private static final String QUOTA_WRAP_UP = """
            [系统提示] 今日 AI token 额度即将用完，本轮不要再调用任何工具。请直接基于已获得的信息给出最终回答，并用一句话说明还有哪些内容未能核实。
            """;

    private final ChatClient chatClient;
    private final ToolCallingManager toolCallingManager;
    private final AgentToolRegistry toolRegistry;
    private final AgentSkillService skillService;
    private final AiProperties properties;
    private final PromptBuilder promptBuilder;
    private final DocCorpusRegistry corpusRegistry;
    private final AiAdminSettingsService settings;
    private final AiUsageService usageService;
    private final AiProfileService profileService;
    private final AiMemoryService memoryService;
    private final int maxRounds;
    private final long turnTimeoutMs;
    /**
     * Provider retries of a round that failed before a single token reached the client.
     *
     * <p>A stream cannot be retried once it has emitted something: the browser already rendered
     * those tokens and a replay would duplicate them. Up to that point the attempt is invisible, so
     * a transient 503/429 is worth one more try instead of turning it into a failed turn. {@code 0}
     * disables it.</p>
     */
    private final int retryAttempts;
    private final long retryBackoffMs;
    /** Below this much remaining daily budget no new tool batch starts; the turn wraps up instead. */
    private final long quotaFloorTokens;
    /** Zone of the per-turn clock block handed to the model, so "today" is never inferred. */
    private final ZoneId turnZone;
    /** Whether each model round logs the assembled request and response for local debugging. */
    private final boolean debugLogging;

    public AiAgentService(ChatModel chatModel, ToolCallingManager toolCallingManager,
                          AgentToolRegistry toolRegistry, AgentSkillService skillService,
                          AiProperties properties, PromptBuilder promptBuilder, DocCorpusRegistry corpusRegistry,
                          AiAdminSettingsService settings,
                          AiUsageService usageService, AiProfileService profileService, AiMemoryService memoryService,
                          @Value("${app.ai.agent.max-rounds:18}") int maxRounds,
                          @Value("${app.ai.agent.turn-timeout-ms:150000}") long turnTimeoutMs,
                          @Value("${app.ai.agent.retry-attempts:1}") int retryAttempts,
                          @Value("${app.ai.agent.retry-backoff-ms:400}") long retryBackoffMs,
                          @Value("${app.ai.agent.quota-floor-tokens:10000}") long quotaFloorTokens,
                          @Value("${app.ai.agent.time-zone:Asia/Shanghai}") String timeZone,
                          @Value("${app.ai.agent.debug-logging:false}") boolean debugLogging) {
        this.chatClient = ChatClient.builder(chatModel).build();
        this.toolCallingManager = toolCallingManager;
        this.toolRegistry = toolRegistry;
        this.skillService = skillService;
        this.properties = properties;
        this.promptBuilder = promptBuilder;
        this.corpusRegistry = corpusRegistry;
        this.settings = settings;
        this.usageService = usageService;
        this.profileService = profileService;
        this.memoryService = memoryService;
        this.maxRounds = Math.max(1, maxRounds);
        this.turnTimeoutMs = Math.max(1L, turnTimeoutMs);
        this.retryAttempts = Math.max(0, retryAttempts);
        this.retryBackoffMs = Math.max(1L, retryBackoffMs);
        this.quotaFloorTokens = Math.max(0L, quotaFloorTokens);
        this.turnZone = ZoneId.of(timeZone);
        this.debugLogging = debugLogging;
    }

    /**
     * Runs one complete agent turn (no streaming).
     *
     * <p>The turn budget is checked between rounds only: a synchronous provider call cannot be
     * interrupted, so this path can overshoot by at most one model call plus one tool batch. The
     * streaming path bounds each round itself.</p>
     *
     * @param question user question
     * @param history previous turns
     * @param skillNames skills the user selected for this turn (empty = automatic)
     * @param allowWeb whether the user allowed web search for this turn
     * @param uid authenticated user id whose daily token quota is charged
     * @param conversationUuid conversation that owns this turn, used as the memory source
     * @return answer + citations + tool trace
     */
    public AgentAnswer answer(String question, List<ChatTurn> history, List<String> skillNames,
            boolean allowWeb, long uid, String conversationUuid) {
        AiSettings runtime = requireEnabled();
        String sanitized = sanitizeQuestion(question);
        List<Skill> selected = skillService.resolveSelected(skillNames, runtime);
        AgentTrace trace = createTraceWithSkill(selected, String.valueOf(uid), conversationUuid);
        // No run: this path has no live channel, so the tools publish no steps — but they still get
        // their per-call deadline.
        AgentRequest request = request(sanitized, history, selected, allowWeb, trace, runtime, uid, null);
        AiUsageTracker session = usageService.start(uid, request.estimatedInputTokens());
        AgentTurnControl control = newControl(null, request, session);
        try {
            ChatResponse response = promptOf(request)
                    .advisors(withDebugLogging(toolLoop(control)))
                    .call()
                    .chatResponse();
            String answer = textOf(response).trim();
            session.append(answer);
            return new AgentAnswer(answer, trace.sources(), trace.calls(), trace.skills(),
                    trace.hasSources(), session.finish());
        } catch (RuntimeException ex) {
            session.finish();
            throw ex;
        }
    }

    /**
     * Starts one agent turn and returns the answer event stream.
     *
     * <p>Tool rounds run before the tokens of the next round; the trace is complete when the flux
     * completes. The first event is always a {@code thinking} step, so the browser can open its
     * progress timeline before the model produces anything.</p>
     *
     * @param question user question
     * @param history previous turns
     * @param skillNames skills the user selected for this turn (empty = automatic)
     * @param allowWeb whether the user allowed web search for this turn
     * @param uid authenticated user id whose daily token quota is charged
     * @param conversationUuid conversation that owns this turn, used as the memory source
     * @return trace + event stream
     */
    public PreparedAgent prepare(
            String question,
            List<ChatTurn> history,
            List<String> skillNames,
            boolean allowWeb,
            long uid,
            String conversationUuid
    ) {
        AiSettings runtime = requireEnabled();
        String sanitized = sanitizeQuestion(question);
        List<Skill> selected = skillService.resolveSelected(skillNames, runtime);

        AgentTrace trace = createTraceWithSkill(selected, String.valueOf(uid), conversationUuid);
        AgentRun run = new AgentRun();
        AgentRequest request = request(sanitized, history, selected, allowWeb, trace, runtime, uid, run);
        AiUsageTracker session = usageService.start(uid, request.estimatedInputTokens());
        AgentTurnControl control = newControl(run, request, session);
        Flux<AiStreamChunk> chunks = run.events()
                .doOnSubscribe(ignored -> {
                    run.step(AiStreamChunk.Step.thinking());
                    stream(request, control, run);
                })
                .doOnNext(chunk -> session.append(chunk.text()))
                .doFinally(ignored -> session.finish());
        return new PreparedAgent(trace, chunks, session);
    }

    /**
     * Starts the streaming tool loop for one turn and forwards its chunks into the turn sink.
     *
     * <p>The per-round timeout and retry advisor sits inside the tool-calling advisor, so each
     * model round is bounded separately while tool execution stays between rounds. Usage is
     * recorded per round by {@link NitroToolCallingAdvisor}; stream chunks are only forwarded.</p>
     *
     * @param request turn request (messages, tools and trace)
     * @param control per-turn deadline, quota and cancellation state
     * @param run     turn stream that receives tokens and steps
     */
    private void stream(AgentRequest request, AgentTurnControl control, AgentRun run) {
        NitroToolCallingAdvisor loop = toolLoop(control);
        RoundResilienceAdvisor resilience = new RoundResilienceAdvisor(control, retryAttempts,
                retryBackoffMs);
        Flux<ChatResponse> responses = promptOf(request)
                .advisors(withDebugLogging(loop, resilience))
                .stream()
                .chatResponse();
        run.track(responses
                .doOnNext(response -> emit(run, AiStreamChunk.from(response)))
                .subscribe(ignored -> {
                }, run::fail, run::complete));
    }

    private static void emit(AgentRun run, AiStreamChunk chunk) {
        // A frame may carry only the stop reason (empty text, no usage): dropping it lost
        // `truncated`, so an answer cut by max-tokens offered no "continue" affordance.
        if (chunk.hasVisiblePayload()) {
            run.emit(chunk);
        }
    }

    /**
     * @param run     live turn stream, or {@code null} on the non-streaming path
     * @param request turn request
     * @param session quota accounting of this turn
     * @return per-turn state shared by the advisors and the tool guard
     */
    private AgentTurnControl newControl(AgentRun run, AgentRequest request, AiUsageTracker session) {
        return new AgentTurnControl(session, run, maxRounds, quotaFloorTokens, turnTimeoutMs,
                AgentTurnControl.deadlineAfter(turnTimeoutMs),
                !request.toolCallbacks().isEmpty());
    }

    /**
     * @param control per-turn state
     * @return the tool-calling advisor wired with the guarded manager and per-turn state
     */
    private NitroToolCallingAdvisor toolLoop(AgentTurnControl control) {
        return new NitroToolCallingAdvisor(
                new ToolExecutionGuard(toolCallingManager, control, QUOTA_WRAP_UP), control);
    }

    /**
     * Adds the per-round request/response logger only when local debug logging is enabled.
     *
     * @param turnAdvisors advisors that drive the turn
     * @return the turn advisors, optionally preceded by the debug logger inside the tool loop
     */
    private Advisor[] withDebugLogging(Advisor... turnAdvisors) {
        if (!debugLogging) {
            return turnAdvisors;
        }
        Advisor[] advisors = new Advisor[turnAdvisors.length + 1];
        advisors[0] = new SimpleLoggerAdvisor(DEBUG_LOG_ADVISOR_ORDER);
        System.arraycopy(turnAdvisors, 0, advisors, 1, turnAdvisors.length);
        return advisors;
    }

    /**
     * @param request turn request
     * @return request spec carrying the turn messages, tools and trace context
     */
    private ChatClient.ChatClientRequestSpec promptOf(AgentRequest request) {
        return chatClient.prompt()
                .messages(request.messages())
                .tools(request.toolCallbacks())
                .toolContext(Map.of(AgentTrace.CONTEXT_KEY, request.trace()));
    }

    /**
     * Builds the messages and the tool set of one turn.
     * <p>
     * One settings read for the whole turn: the switches come from the snapshot already loaded
     * by requireEnabled(), and the administrator's disable list is fetched once instead of once
     * per tool. `allowWeb` is the user's consent only — whether the provider is configured is
     * the tool's own business, so it must not be folded in here.
     * @param question  sanitized question
     * @param history   previous turns
     * @param selected  skills the user selected, possibly empty
     * @param allowWeb  whether web search may be offered
     * @param trace     turn trace shared with the tools
     * @param runtime   current admin settings
     * @param uid       authenticated user id
     * @param run       turn stream for live tool markers, or {@code null} on the non-streaming path
     * @return messages, callbacks plus the input-token estimate used for quota reservation
     */
    private AgentRequest request(String question, List<ChatTurn> history, List<Skill> selected,
            boolean allowWeb, AgentTrace trace, AiSettings runtime, long uid,
            AgentRun run) {
        List<ToolCallback> callbacks = new ArrayList<>();
        List<AgentTool> turnTools = toolRegistry.forTurn(runtime, settings.disabledTools(), allowWeb);
        List<String> toolNames = new ArrayList<>(turnTools.size());
        for (AgentTool tool : turnTools) {
            trace.registerRender(tool.name(), tool.render());
            callbacks.add(track(tool, run, trace));
            toolNames.add(tool.name());
        }
        // The system prompt stays identical across turns so the provider can reuse its cached
        // prefix; everything that depends on this question goes into the user message.
        String context = userContext(uid, question);
        String system = promptBuilder.agentSystem(
                skillService.catalog(runtime), selected, corpusRegistry.collections(), toolNames);
        String user = promptBuilder.agentUser(question, history, ZonedDateTime.now(turnZone), context);
        List<Message> messages = List.of(new SystemMessage(system), new UserMessage(user));
        return new AgentRequest(
                messages,
                callbacks,
                trace,
                AiTokenUsageMeter.estimateTokens(system + user)
        );
    }

    /**
     * @param tool  registered tool
     * @param run   turn stream, or {@code null} when there is no live channel
     * @param trace turn trace
     * @return the callback wrapped so it enforces its deadline and publishes step markers
     */
    private static ToolCallback track(AgentTool tool, AgentRun run, AgentTrace trace) {
        return new StepTrackingToolCallback(tool.callback(), run, trace, tool.timeoutMs(),
                tool.render());
    }

    /**
     * Loads the user's profile and question-relevant memories for the user message.
     *
     * <p>Personalization is best-effort: a database failure must not take down chat, so the turn
     * continues without this block and the failure is logged.</p>
     *
     * <p>It is not part of the system prompt because recalled memories change per question: a
     * changing head would turn every request into a prefix-cache miss for the whole history.</p>
     */
    private String userContext(long uid, String question) {
        try {
            String profile = profileService.promptBlock(uid);
            List<MemoryView> recalled = memoryService.recall(uid, question, 3);
            return promptBuilder.agentContext(profile, recalled);
        } catch (RuntimeException ex) {
            log.warn("Failed to assemble user context for uid {}: {}", uid, ex.getMessage());
            return "";
        }
    }

    private static String textOf(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        return Objects.requireNonNullElse(response.getResult().getOutput().getText(), "");
    }

    // Selected skills are inlined into the system prompt, so no loadSkill call occurs;
    // record them here so the UI can still show which workflows were applied.
    @NotNull
    private static AgentTrace createTraceWithSkill(List<Skill> skills, String userId,
            String conversationUuid) {
        AgentTrace trace = new AgentTrace(userId, conversationUuid);
        for (Skill skill : skills) {
            trace.addSkill(skill.name());
        }
        return trace;
    }

    /**
     * Validates and trims the user question before it enters the turn.
     *
     * @param question raw question
     * @return the trimmed question
     * @throws ResponseStatusException 400 when blank or longer than {@code app.ai.max-question-chars}
     */
    private String sanitizeQuestion(String question) {
        String sanitized = question == null ? "" : question.trim();
        if (sanitized.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question must not be blank");
        }
        int maxCharacters = properties.maxQuestionChars();
        if (maxCharacters > 0 && sanitized.length() > maxCharacters) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Question is too long (max " + maxCharacters + " characters)");
        }
        return sanitized;
    }

    private AiSettings requireEnabled() {
        AiSettings runtime = settings.get();
        if (!properties.enabled() || !runtime.aiEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI assistant is disabled");
        }
        if (!runtime.agentEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI agent mode is disabled");
        }
        return runtime;
    }

    private record AgentRequest(List<Message> messages, List<ToolCallback> toolCallbacks,
            AgentTrace trace, int estimatedInputTokens) {
    }
}
