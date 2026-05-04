package com.mealhub.ratelimit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {
    int windowSeconds() default 10;

    int maxRequests() default 20;

    RateLimitKeyType keyType() default RateLimitKeyType.IP_USER;

    String message() default "Too many requests";
}
