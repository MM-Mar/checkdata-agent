package com.checkdata.agent.auth.service;

import cn.dev33.satoken.stp.StpUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

@Slf4j
@Service
public class LoginFailService {

    private static final int FAIL_THRESHOLD = 5;
    private static final long FAIL_WINDOW_MS = 5 * 60 * 1000L;
    private static final long LOCK_DURATION_MS = 15 * 60 * 1000L;

    private final ConcurrentHashMap<String, Deque<Long>> failRecords = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> lockUntil = new ConcurrentHashMap<>();

    public boolean isLocked(String clientIp) {
        Long until = lockUntil.get(clientIp);
        if (until == null) return false;
        if (System.currentTimeMillis() < until) return true;
        lockUntil.remove(clientIp);
        failRecords.remove(clientIp);
        return false;
    }

    public String getLockRemainingMsg(String clientIp) {
        Long until = lockUntil.get(clientIp);
        if (until == null) return null;
        long remainingSec = (until - System.currentTimeMillis()) / 1000;
        if (remainingSec <= 0) {
            lockUntil.remove(clientIp);
            return null;
        }
        long minutes = remainingSec / 60;
        long seconds = remainingSec % 60;
        return String.format("IP [%s] 登录失败次数过多，请 %d分%d秒后再试", clientIp, minutes, seconds);
    }

    public void recordFail(String clientIp) {
        long now = System.currentTimeMillis();
        Deque<Long> deque = failRecords.computeIfAbsent(clientIp, k -> new ConcurrentLinkedDeque<>());
        deque.addLast(now);
        evictExpired(deque, now);

        if (deque.size() >= FAIL_THRESHOLD) {
            lockUntil.put(clientIp, now + LOCK_DURATION_MS);
            log.warn("IP [{}] 触发登录失败锁定，窗口内失败 {} 次，锁定 {} 分钟", clientIp, deque.size(), LOCK_DURATION_MS / 60000);
        }
    }

    public void clear(String clientIp) {
        failRecords.remove(clientIp);
        lockUntil.remove(clientIp);
    }

    private void evictExpired(Deque<Long> deque, long now) {
        long cutoff = now - FAIL_WINDOW_MS;
        while (!deque.isEmpty() && deque.peekFirst() < cutoff) {
            deque.pollFirst();
        }
    }
}