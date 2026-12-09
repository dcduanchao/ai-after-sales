package com.dc.aftersales.identity;

import com.dc.aftersales.common.ApiProblem;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {
    private final UserMapper users;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    // Run a BCrypt check even when the username does not exist.
    private final String dummyHash = passwords.encode(UUID.randomUUID().toString());

    public record CurrentUser(long id, String username, List<String> roles) {
        public static final String ATTRIBUTE = "afterSalesCurrentUser";
    }

    public AuthService(UserMapper users) {
        this.users = users;
    }

    CurrentUser login(String username, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw invalidCredentials();
        UserRow user = users.byUsername(username);
        String hash = user == null ? dummyHash : user.getPasswordHash();
        if (!passwords.matches(password, hash) || !allowed(user)) throw invalidCredentials();
        return current(user);
    }

    CurrentUser authenticated(long userId) {
        UserRow user = users.selectById(userId);
        if (!allowed(user)) throw unauthenticated();
        return current(user);
    }

    private boolean allowed(UserRow user) {
        return user != null && Boolean.TRUE.equals(user.getEnabled());
    }

    private CurrentUser current(UserRow user) {
        return new CurrentUser(user.getId(), user.getUsername(), List.copyOf(users.roles(user.getId())));
    }

    private static ApiProblem invalidCredentials() {
        return new ApiProblem(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "用户名或密码错误");
    }

    static ApiProblem unauthenticated() {
        return new ApiProblem(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请重新登录");
    }
}
