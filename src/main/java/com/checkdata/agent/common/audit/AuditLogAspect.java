package com.checkdata.agent.common.audit;

import cn.dev33.satoken.stp.StpUtil;
import com.checkdata.agent.common.R;
import com.checkdata.agent.sys.entity.SysAuditLog;
import com.checkdata.agent.sys.mapper.SysAuditLogMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.time.LocalDateTime;

@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class AuditLogAspect {

    private final SysAuditLogMapper auditMapper;

    @Qualifier("jdbcTemplate")
    private final JdbcTemplate jdbcTemplate;

    @Around("@annotation(auditLog)")
    public Object around(ProceedingJoinPoint pjp, AuditLog auditLog) throws Throwable {
        Method method = ((MethodSignature) pjp.getSignature()).getMethod();
        String module = auditLog.module();
        String action = auditLog.action();

        Long operatorId = null;
        String operatorUsername = null;
        try {
            if (StpUtil.isLogin()) {
                operatorId = StpUtil.getLoginIdAsLong();
                Object nameObj = StpUtil.getSession().get("username");
                if (nameObj != null) {
                    operatorUsername = nameObj.toString();
                }
            }
        } catch (Exception ignored) {
        }
        // 会话里没有 username 时按 operatorId 查 sys_user，避免审计记成 anonymous
        if (operatorUsername == null && operatorId != null && operatorId > 0) {
            try {
                operatorUsername = jdbcTemplate.queryForObject(
                        "SELECT username FROM sys_user WHERE id = ?", String.class, operatorId);
            } catch (Exception ignored) {
            }
        }

        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        HttpServletRequest request = attrs != null ? attrs.getRequest() : null;
        String clientIp = request != null ? resolveClientIp(request) : null;
        String userAgent = request != null ? request.getHeader("User-Agent") : null;

        SysAuditLog audit = new SysAuditLog();
        audit.setModule(module);
        audit.setAction(action);
        audit.setOperatorId(operatorId != null ? operatorId : -1L);
        audit.setOperatorUsername(operatorUsername != null ? operatorUsername : "anonymous");
        audit.setClientIp(clientIp);
        audit.setUserAgent(userAgent);
        audit.setCreatedAt(LocalDateTime.now());

        long start = System.currentTimeMillis();
        boolean success = false;
        String errorMsg = null;
        Object result = null;
        try {
            result = pjp.proceed();
            success = true;
            if (result instanceof R<?> r && r.getData() instanceof com.checkdata.agent.auth.dto.LoginUserVO vo) {
                audit.setOperatorId(vo.getId());
                audit.setOperatorUsername(vo.getUsername());
            }
        } catch (Throwable t) {
            errorMsg = t.getClass().getSimpleName() + ": " + truncate(t.getMessage(), 200);
            throw t;
        } finally {
            audit.setDurationMs((int) (System.currentTimeMillis() - start));
            audit.setSuccess(success);
            audit.setErrorMsg(success ? null : truncate(errorMsg, 500));
            try {
                auditMapper.insert(audit);
            } catch (Exception e) {
                log.error("审计日志落库失败", e);
            }
        }
        return result;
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

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}