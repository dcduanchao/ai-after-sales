package com.dc.aftersales.identity;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile({"dev", "e2e"})
public class DemoSeed implements ApplicationRunner {
    private final DemoSeedMapper mapper;
    private final PasswordEncoder encoder;
    private final Clock clock;
    private final String password;

    public DemoSeed(DemoSeedMapper mapper, PasswordEncoder encoder, Clock clock,
            @Value("${DEMO_PASSWORD:}") String password) {
        this.mapper = mapper;
        this.encoder = encoder;
        this.clock = clock;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (password.length() < 8 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("dev/e2e profile requires DEMO_PASSWORD (8–72 UTF-8 bytes)");
        }
        Instant now = clock.instant();
        mapper.stores();
        user(11, "a1", 1, "CUSTOMER");
        user(12, "a2", 1, "CUSTOMER");
        user(21, "s1", 1, "STAFF");
        user(22, "s2", 2, "STAFF");
        order(1001, 10011, "A-1001", 11, "空调", 299900, now, 3);
        order(1002, 10021, "A-1002", 12, "电风扇", 15900, now, 3);
        order(1003, 10031, "A-1003", 11, "空气净化器", 99900, now, 8);
    }

    private void user(long id, String username, long store, String role) {
        mapper.user(id, username, encoder.encode(password));
        mapper.role(id, store, role);
    }

    private void order(long id, long item, String number, long buyer, String product, long amount, Instant now, int days) {
        mapper.order(id, buyer, number, now.minus(10, ChronoUnit.DAYS));
        mapper.item(item, id, product, amount, now.minus(days, ChronoUnit.DAYS));
    }
}
