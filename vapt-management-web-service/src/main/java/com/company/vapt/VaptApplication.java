package com.company.vapt;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@SpringBootApplication
@EnableScheduling
public class VaptApplication {

    // A dedicated mail scheduler can cause Boot to skip the default scheduler.
    // Keep imports and exports on a separate shared pool even when mail is enabled.
    @Bean
    @Primary
    public ThreadPoolTaskScheduler taskScheduler(@Value("${spring.task.scheduling.pool.size:4}") int size) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(size);
        scheduler.setThreadNamePrefix("vapt-worker-");
        return scheduler;
    }

    public static void main(String[] args) {
        SpringApplication.run(VaptApplication.class, args);
    }
}

