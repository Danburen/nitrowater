package cn.nitrowater.server.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Dedicated scheduler for SSE keep-alive comments; no business work runs on these threads. */
@Configuration
public class SseSchedulerConfig {

    /** @return a small daemon scheduler that Spring shuts down with the application */
    @Bean
    public ThreadPoolTaskScheduler sseKeepAliveScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("sse-keepalive-");
        scheduler.setDaemon(true);
        scheduler.initialize();
        return scheduler;
    }
}
