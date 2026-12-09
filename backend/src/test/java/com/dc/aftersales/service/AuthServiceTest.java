package com.dc.aftersales.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.dc.aftersales.common.ApiProblem;
import com.dc.aftersales.dao.UserMapper;
import com.dc.aftersales.entity.UserRow;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AuthServiceTest {
    @Test
    void enabledDemoAccountCanLogInAndDisabledAccountCannot() {
        UserMapper users = mock(UserMapper.class);
        UserRow demo = mock(UserRow.class);
        when(demo.getId()).thenReturn(11L);
        when(demo.getUsername()).thenReturn("a1");
        when(demo.getPasswordHash()).thenReturn("$2a$10$9RSQxq5JkxeGWvOXIxs46u8qdtn3mceEE0K8tydFjD8AdCx83dCba");
        when(demo.getEnabled()).thenReturn(true);
        when(users.byUsername("a1")).thenReturn(demo);
        when(users.selectById(11L)).thenReturn(demo);
        when(users.roles(11L)).thenReturn(List.of("CUSTOMER"));

        AuthService auth = new AuthService(users);
        assertEquals(List.of("CUSTOMER"), auth.login("a1", "123456").roles());
        assertEquals("a1", auth.authenticated(11L).username());
        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiProblem.class, () -> auth.login("a1", "wrong")).code());
        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiProblem.class, () -> auth.login("unknown", "123456")).code());

        when(demo.getEnabled()).thenReturn(false);
        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiProblem.class, () -> auth.login("a1", "123456")).code());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ApiProblem.class, () -> auth.authenticated(11L)).status());
    }
}
