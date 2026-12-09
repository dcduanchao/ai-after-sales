package com.dc.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.dc.common.ApiProblem;
import com.dc.entity.AppUser;
import com.dc.mapper.AppUserMapper;
import com.dc.mapper.UserStoreRoleMapper;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AuthServiceTest {
    @Test
    void enabledDemoAccountCanLogInAndDisabledAccountCannot() {
        AppUserMapper users = mock(AppUserMapper.class);
        UserStoreRoleMapper roles = mock(UserStoreRoleMapper.class);
        AppUser demo = new AppUser();
        demo.setId(11L);
        demo.setUsername("a1");
        demo.setPasswordHash("$2a$10$9RSQxq5JkxeGWvOXIxs46u8qdtn3mceEE0K8tydFjD8AdCx83dCba");
        demo.setEnabled(1);
        when(users.byUsername("a1")).thenReturn(demo);
        when(users.selectById(11L)).thenReturn(demo);
        when(roles.roles(11L)).thenReturn(List.of("CUSTOMER"));

        AuthService auth = new AuthService(users, roles);
        assertEquals(List.of("CUSTOMER"), auth.login("a1", "123456").roles());
        assertEquals("a1", auth.authenticated(11L).username());
        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiProblem.class, () -> auth.login("a1", "wrong")).code());
        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiProblem.class, () -> auth.login("unknown", "123456")).code());

        demo.setEnabled(0);
        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiProblem.class, () -> auth.login("a1", "123456")).code());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ApiProblem.class, () -> auth.authenticated(11L)).status());
    }
}
