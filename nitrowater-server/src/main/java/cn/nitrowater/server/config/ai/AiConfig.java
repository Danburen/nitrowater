package cn.nitrowater.server.config.ai;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Enables the AI configuration properties.
 *
 * <p>Tool wiring lives in {@code AgentToolRegistry}: it scans the tool beans for their
 * {@code @Tool} methods and keeps the gates next to them. This class intentionally does not build a
 * tool provider any more.</p>
 *
 * <p>There is deliberately no shared {@code ChatClient} bean. The agent creates its own
 * {@code ChatClient} and attaches a per-turn {@code ToolCallingAdvisor} subclass plus a
 * tool-execution guard; those add the product boundaries — per-call deadlines, per-turn timeout and
 * retry, round cap, quota wrap-up and cancellation — while Spring AI keeps ownership of the tool
 * loop; see {@code AiAgentService}.</p>
 */
@Configuration
@EnableConfigurationProperties({AiProperties.class, WebSearchProperties.class,
        ModerationProperties.class, ContextProperties.class})
public class AiConfig {
}
