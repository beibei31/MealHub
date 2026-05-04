package com.mealhub.config.props;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "mealhub.canal")
public record CanalProperties(
        boolean enabled,
        String host,
        int port,
        String destination,
        String username,
        String password,
        String filter,
        int batchSize,
        int pollIntervalMs) {
}
