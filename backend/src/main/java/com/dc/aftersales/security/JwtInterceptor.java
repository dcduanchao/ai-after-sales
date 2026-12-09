package com.dc.aftersales.security;

import com.dc.aftersales.common.ApiProblem;
import com.dc.aftersales.dto.CurrentUser;
import com.dc.aftersales.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class JwtInterceptor implements HandlerInterceptor {
    private final JwtTokens tokens;
    private final AuthService auth;

    public JwtInterceptor(JwtTokens tokens, AuthService auth) {
        this.tokens = tokens;
        this.auth = auth;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || header.length() > 4096 || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw ApiProblem.unauthenticated();
        }
        CurrentUser user = auth.authenticated(tokens.verify(header.substring(7)));
        if (handler instanceof HandlerMethod method) {
            RequireRole role = method.getMethodAnnotation(RequireRole.class);
            if (role == null) role = method.getBeanType().getAnnotation(RequireRole.class);
            if (role != null && !user.roles().contains(role.value())) {
                throw new ApiProblem(HttpStatus.FORBIDDEN, "FORBIDDEN", "没有操作权限");
            }
        }
        request.setAttribute(CurrentUser.ATTRIBUTE, user);
        return true;
    }
}
