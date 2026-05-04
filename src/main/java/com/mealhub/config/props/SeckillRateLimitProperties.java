package com.mealhub.config.props;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "mealhub.ratelimit.seckill")
public record SeckillRateLimitProperties(int windowSeconds, int maxRequests) {
}
