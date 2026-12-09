package com.dc.aftersales.identity;

import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Activates demo users explicitly inserted by the SQL, never creates records at startup. */
@Component
@Profile({"dev", "e2e"})
public class DemoSeed implements ApplicationRunner {
    private final DemoSeedMapper mapper;
    private final PasswordEncoder encoder;
    private final String password;

    public DemoSeed(DemoSeedMapper mapper, PasswordEncoder encoder,
            @Value("${DEMO_PASSWORD:}") String password) {
        this.mapper = mapper;
        this.encoder = encoder;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (mapper.pendingAccountCount() == 0) return;
        if (password.length() < 8 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Pending demo accounts require DEMO_PASSWORD (at least 8 characters, at most 72 UTF-8 bytes)");
        }
        mapper.activateDemoAccounts(encoder.encode(password));
    }
}
