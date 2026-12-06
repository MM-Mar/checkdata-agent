package com.checkdata.agent.config;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.router.SaRouter;
import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Set;

/**
 * Sa-Token 配置：
 * 1. 注册全局拦截器，对除登录接口、静态资源外的所有接口做登录校验
 * 2. /sys/** 强制要求 admin 角色
 */
@Configuration
public class SaTokenConfig implements WebMvcConfigurer {

    /**
     * 静态资源扩展名（命中后跳过登录校验）
     */
    private static final Set<String> STATIC_EXTENSIONS = Set.of(
            "html", "js", "css", "map",
            "png", "jpg", "jpeg", "gif", "svg", "ico", "webp",
            "woff", "woff2", "ttf", "eot",
            "json", "txt", "md"
    );

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SaInterceptor(handler -> {
            // 全局登录校验：排除登录接口、根路径（交给静态资源处理器转发到 index.html）、静态资源
            SaRouter.match("/**")
                    .notMatch("/auth/login")
                    .notMatch("/")
                    .notMatch("/actuator/health")
                    .check(r -> {
                        if (isStaticResource()) {
                            return;
                        }
                        StpUtil.checkLogin();
                    });

            // UserController (/sys/user/**) — 整体 admin
            SaRouter.match("/sys/user/**")
                    .check(r -> StpUtil.checkRole("admin"));

            // UserProfileController (/sys/profile/**) — 所有登录用户可 GET/PUT 自己的档案
            SaRouter.match("/sys/profile/**")
                    .check(r -> StpUtil.checkLogin());

            // RoleController (/sys/role/**) — GET 放行，写操作 admin
            SaRouter.match("/sys/role/**")
                    .check(r -> requireAdminOnWrite());

            // DeptController (/sys/dept/**) — GET 放行，写操作 admin
            SaRouter.match("/sys/dept/**")
                    .check(r -> requireAdminOnWrite());

            // SkillController (/api/skills) — GET 放行，写操作 admin
            SaRouter.match("/api/skills")
                    .check(r -> requireAdminOnWrite());
            SaRouter.match("/api/skills/**")
                    .check(r -> requireAdminOnWrite());

            // ConversationController (/conversations/**) — 整体强制 admin
            SaRouter.match("/conversations/**")
                    .check(r -> StpUtil.checkRole("admin"));

            // SessionController (/session/**) — GET checkLogin + 写操作 admin
            SaRouter.match("/session/**")
                    .check(r -> {
                        HttpServletRequest req = currentRequest();
                        String method = req != null ? req.getMethod() : "GET";
                        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)) {
                            StpUtil.checkLogin();
                        } else {
                            StpUtil.checkRole("admin");
                        }
                    });

            // FileController (/api/files/**) — 整体强制 admin
            SaRouter.match("/api/files/**")
                    .check(r -> StpUtil.checkRole("admin"));

            // AuditLogController (/audit/**) — 整体强制 admin
            SaRouter.match("/audit/**")
                    .check(r -> StpUtil.checkRole("admin"));

            // TableQueryController (/data/**) — GET checkLogin / export admin / POST PUT DELETE admin
            SaRouter.match("/data/**")
                    .check(r -> {
                        HttpServletRequest req = currentRequest();
                        String method = req != null ? req.getMethod() : "GET";
                        String uri = req != null ? req.getRequestURI() : "";
                        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method) || "OPTIONS".equalsIgnoreCase(method)) {
                            if (uri.contains("/export")) {
                                StpUtil.checkRole("admin");
                            } else {
                                StpUtil.checkLogin();
                            }
                        } else {
                            StpUtil.checkRole("admin");
                        }
                    });
        })).addPathPatterns("/**");
    }

    private void requireAdminOnWrite() {
        HttpServletRequest req = currentRequest();
        if (req == null) {
            StpUtil.checkRole("admin");
            return;
        }
        String method = req.getMethod();
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method) || "OPTIONS".equalsIgnoreCase(method)) {
            return;
        }
        StpUtil.checkRole("admin");
    }

    private HttpServletRequest currentRequest() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        return attrs != null ? attrs.getRequest() : null;
    }

    /**
     * 判断当前请求是否是静态资源（按扩展名）。
     */
    private boolean isStaticResource() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return false;
        }
        HttpServletRequest request = attrs.getRequest();
        String uri = request.getRequestURI();
        int dotIndex = uri.lastIndexOf('.');
        if (dotIndex == -1) {
            return false;
        }
        String ext = uri.substring(dotIndex + 1).toLowerCase();
        return STATIC_EXTENSIONS.contains(ext);
    }
}