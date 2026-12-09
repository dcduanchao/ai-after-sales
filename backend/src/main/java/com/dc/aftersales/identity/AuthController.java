package com.dc.aftersales.identity;

import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    public record Profile(String username, List<String> roles) { }
    public record Csrf(String headerName, String token) { }

    @GetMapping("/csrf")
    Csrf csrf(CsrfToken token) { return new Csrf(token.getHeaderName(), token.getToken()); }

    @GetMapping("/me")
    Profile me(Authentication auth) { return SecurityConfig.profile(auth); }
}
