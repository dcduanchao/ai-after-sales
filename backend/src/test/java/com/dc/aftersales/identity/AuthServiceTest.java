package com.dc.aftersales.identity;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.dc.aftersales.common.ApiProblem;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;

class AuthServiceTest {
    @Test
    void defaultDemoAccountCannotLogInOrUseAnIssuedTokenInProduction() {
        UserMapper users = mock(UserMapper.class);
        UserRow demo = mock(UserRow.class);
        when(demo.getId()).thenReturn(11L);
        when(demo.getUsername()).thenReturn("a1");
        when(demo.getPasswordHash()).thenReturn("$2a$10$9RSQxq5JkxeGWvOXIxs46u8qdtn3mceEE0K8tydFjD8AdCx83dCba");
        when(demo.getEnabled()).thenReturn(true);
        when(users.byUsername("a1")).thenReturn(demo);
        when(users.selectById(11L)).thenReturn(demo);
        when(users.roles(11L)).thenReturn(List.of("CUSTOMER"));

        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("prod", "dev");
        AuthService prod = new AuthService(users, production);
        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiProblem.class, () -> prod.login("a1", "123456")).code());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ApiProblem.class, () -> prod.authenticated(11L)).status());

        MockEnvironment development = new MockEnvironment();
        development.setActiveProfiles("dev");
        AuthService dev = new AuthService(users, development);
        assertEquals(List.of("CUSTOMER"), dev.login("a1", "123456").roles());
        assertEquals("a1", dev.authenticated(11L).username());
    }
}
