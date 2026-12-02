package com.yasiru.wallet.config;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AppConfig {
    @Bean
    public Clock clock(@Value("${app.time-zone:Asia/Colombo}") String zone) {
        return Clock.system(ZoneId.of(zone));
    }
}
