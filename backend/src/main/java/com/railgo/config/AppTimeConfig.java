package com.railgo.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class AppTimeConfig {

    public static final ZoneId RAILWAY_ZONE = ZoneId.of("Asia/Kolkata");

    @Bean
    public Clock railwayClock() {
        return Clock.system(RAILWAY_ZONE);
    }
}
