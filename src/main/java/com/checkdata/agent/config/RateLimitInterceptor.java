package com.checkdata.agent.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    /** 登录接口限流：每分钟 30 次（演示验收套件约 17 次登录，仍可防暴力枚举） */
    private static final int LOGIN_MAX_ATTEMPTS_PER_MINUTE = 30;

    private final Map<String, SlidingWindow> loginWindows = new ConcurrentHashMap<>();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String uri = request.getRequestURI();

        if ("/auth/login".equals(uri) && "POST".equalsIgnoreCase(request.getMethod())) {
            String clientIp = resolveClientIp(request);
            SlidingWindow window = loginWindows.computeIfAbsent(clientIp, k -> new SlidingWindow(LOGIN_MAX_ATTEMPTS_PER_MINUTE, 60_000L));
            if (!window.tryAcquire()) {
                log.warn("[RateLimit] 登录接口触发限流: ip={}, limit={}/min", clientIp, LOGIN_MAX_ATTEMPTS_PER_MINUTE);
                response.setStatus(429);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write("{\"code\":429,\"msg\":\"登录尝试过于频繁，请稍后再试\"}");
                return false;
            }
        }

        return true;
    }

    private static String resolveClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String xri = request.getHeader("X-Real-IP");
        if (xri != null && !xri.isBlank()) {
            return xri.trim();
        }
        return request.getRemoteAddr();
    }

    private static class SlidingWindow {
        private final int maxRequests;
        private final long windowMillis;
        private final AtomicLong count = new AtomicLong(0);
        private volatile long windowStart = System.currentTimeMillis();

        SlidingWindow(int maxRequests, long windowMillis) {
            this.maxRequests = maxRequests;
            this.windowMillis = windowMillis;
        }

        synchronized boolean tryAcquire() {
            long now = System.currentTimeMillis();
            if (now - windowStart > windowMillis) {
                count.set(0);
                windowStart = now;
            }
            if (count.get() >= maxRequests) {
                return false;
            }
            count.incrementAndGet();
            return true;
        }
    }
}