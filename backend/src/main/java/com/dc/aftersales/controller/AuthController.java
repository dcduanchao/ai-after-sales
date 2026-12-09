package com.dc.aftersales.controller;

import com.dc.aftersales.dto.CurrentUser;
import com.dc.aftersales.security.JwtTokens;
import com.dc.aftersales.service.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    public record LoginRequest(@NotBlank @Size(max = 100) String username, @NotBlank @Size(max = 72) String password) { }
    public record LoginResponse(String accessToken, String tokenType, long expiresIn, String username, List<String> roles) { }
    public record Profile(String username, List<String> roles) { }

    private final AuthService auth;
    private final JwtTokens tokens;

    public AuthController(AuthService auth, JwtTokens tokens) {
        this.auth = auth;
        this.tokens = tokens;
    }

    @PostMapping("/login")
    ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        CurrentUser user = auth.login(request.username(), request.password());
        LoginResponse response = new LoginResponse(tokens.issue(user.id()), "Bearer", JwtTokens.LIFETIME.toSeconds(),
                user.username(), user.roles());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
    }

    @GetMapping("/me")
    ResponseEntity<Profile> me(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Profile(user.username(), user.roles()));
    }
}
