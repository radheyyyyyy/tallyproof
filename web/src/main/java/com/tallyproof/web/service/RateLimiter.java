package com.tallyproof.web.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple sliding-window limit kept in memory: at most n hits per key per window.
 * Old keys are dropped every few minutes, and the number of keys is capped, so the limiter itself can't fill memory.
 */
@Component
public class RateLimiter {
    static final int MAX_KEYS = 100_000;
    static final long LONGEST_WINDOW = 3_600_000;
    private final ConcurrentHashMap<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    public boolean allow(String key, int n, long windowMillis) {
        long now = System.currentTimeMillis();
        if (hits.size() >= MAX_KEYS && !hits.containsKey(key)) { purge(); if (hits.size() >= MAX_KEYS) return false; }
        Deque<Long> q = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && now - q.peekFirst() > windowMillis) q.pollFirst();
            if (q.size() >= n) return false;
            q.addLast(now);
            return true;
        }
    }

    @Scheduled(fixedDelay = 300_000)
    public void purge() {
        long now = System.currentTimeMillis();
        hits.entrySet().removeIf(e -> { synchronized (e.getValue()) { Long last = e.getValue().peekLast(); return last == null || now - last > LONGEST_WINDOW; } });
    }
}
