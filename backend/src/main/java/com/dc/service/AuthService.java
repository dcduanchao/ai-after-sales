package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.entity.AppUser;
import com.dc.mapper.AppUserMapper;
import com.dc.mapper.UserStoreRoleMapper;
import com.dc.dto.CurrentUser;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {
    private final AppUserMapper users;
    private final UserStoreRoleMapper roles;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    // Run a BCrypt check even when the username does not exist.
    private final String dummyHash = passwords.encode(UUID.randomUUID().toString());

    public AuthService(AppUserMapper users, UserStoreRoleMapper roles) {
        this.users = users;
        this.roles = roles;
    }

    public CurrentUser login(String username, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw invalidCredentials();
        AppUser user = users.byUsername(username);
        String hash = user == null ? dummyHash : user.getPasswordHash();
        if (!passwords.matches(password, hash) || !allowed(user)) throw invalidCredentials();
        return current(user);
    }

    public CurrentUser authenticated(long userId) {
        AppUser user = users.selectById(userId);
        if (!allowed(user)) throw ApiProblem.unauthenticated();
        return current(user);
    }

    private boolean allowed(AppUser user) {
        return user != null && Integer.valueOf(1).equals(user.getEnabled());
    }

    private CurrentUser current(AppUser user) {
        return new CurrentUser(user.getId(), user.getUsername(), List.copyOf(roles.roles(user.getId())));
    }

    private static ApiProblem invalidCredentials() {
        return new ApiProblem(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "用户名或密码错误");
    }

}
