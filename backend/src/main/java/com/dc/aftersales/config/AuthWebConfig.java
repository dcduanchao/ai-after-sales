package com.dc.aftersales.config;

import com.dc.aftersales.security.JwtInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class AuthWebConfig implements WebMvcConfigurer {
    private final JwtInterceptor jwt;

    public AuthWebConfig(JwtInterceptor jwt) {
        this.jwt = jwt;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(jwt).addPathPatterns("/api/**").excludePathPatterns("/api/v1/auth/login");
    }
}
