package com.yms._core.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Supplies common infrastructure dependencies to application services. */
@Configuration(proxyBeanMethods = false)
class CoreConfiguration {

    /** Supplies a replaceable UTC clock for expiration and persisted instants. */
    @Bean
    Clock applicationClock() {
        return Clock.systemUTC();
    }

    /** Reserves bounded workers for verification mail without blocking REST or STOMP processing. */
    @Bean("verificationMailExecutor")
    TaskExecutor verificationMailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(60);
        executor.setThreadNamePrefix("verify-mail-");
        return executor;
    }
}
