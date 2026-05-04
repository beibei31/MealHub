package com.mealhub.seckill.util;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Component
public class IdGenerator {
    private final AtomicLong seq = new AtomicLong(1);

    public long nextId() {
        long ts = System.currentTimeMillis();
        long n = seq.getAndIncrement() & 0xFFFFF;
        return (ts << 20) | n;
    }
}
