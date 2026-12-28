package com.tabletophelper.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Where the {@code @Scheduled} jobs run, and turning them off (D246). */
class SchedulingConfigTest {

    /** A job that records the thread it first ran on. */
    static class Job {
        final CompletableFuture<String> ranOn = new CompletableFuture<>();

        @Scheduled(fixedDelay = 10)
        void run() {
            ranOn.complete(Thread.currentThread().getName());
        }
    }

    private static AnnotationConfigApplicationContext context(Map<String, Object> properties) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", properties));
        // Stands in for the STOMP broker's scheduler, the only TaskScheduler bean the application has
        context.registerBean("messageBrokerTaskScheduler", TaskScheduler.class, () -> {
            var broker = new ThreadPoolTaskScheduler();
            broker.setThreadNamePrefix("broker-");
            broker.initialize();
            return broker;
        });
        context.register(SchedulingConfig.class);
        context.registerBean("job", Job.class);
        context.refresh();
        return context;
    }

    @Test
    @DisplayName("Jobs run on a thread of their own, not on the broker's scheduler")
    void jobsRunOnTheirOwnThread() throws Exception {
        try (var context = context(Map.of())) {
            String thread = context.getBean(Job.class).ranOn.get(5, TimeUnit.SECONDS);

            assertThat(thread).startsWith("scheduled-job-");
        }
    }

    @Test
    @DisplayName("app.scheduling.enabled: false runs no job")
    void disabledRunsNothing() {
        try (var context = context(Map.of("app.scheduling.enabled", "false"))) {
            assertThat(context.containsBean("schedulingConfig")).isFalse();
            assertThat(context.getBean(Job.class).ranOn).isNotDone();
        }
    }
}
