package com.yms;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Starts the YMS backend and its scheduled maintenance tasks. */
@SpringBootApplication
@EnableScheduling
public class YmsApplication {

    /**
     * Starts the Spring Boot servlet application.
     *
     * @param args arguments passed to Spring Boot
     */
    public static void main(String[] args) {
        SpringApplication.run(YmsApplication.class, args);
    }
}
