package com.dc.aftersales.identity;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile({"dev", "e2e"})
public class DemoSeed implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final Clock clock;
    private final String password;

    public DemoSeed(JdbcTemplate jdbc, PasswordEncoder encoder, Clock clock,
            @Value("${DEMO_PASSWORD:}") String password) {
        this.jdbc = jdbc;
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
        jdbc.update("INSERT INTO store(id,name) VALUES (1,'店铺 A'),(2,'店铺 B') ON DUPLICATE KEY UPDATE id=id");
        user(11, "a1", 1, "CUSTOMER");
        user(12, "a2", 1, "CUSTOMER");
        user(21, "s1", 1, "STAFF");
        user(22, "s2", 2, "STAFF");
        order(1001, 10011, "A-1001", 11, "空调", 299900, now, 3);
        order(1002, 10021, "A-1002", 12, "电风扇", 15900, now, 3);
        order(1003, 10031, "A-1003", 11, "空气净化器", 99900, now, 8);
    }

    private void user(long id, String username, long store, String role) {
        jdbc.update("INSERT INTO app_user(id,username,password_hash) VALUES (?,?,?) ON DUPLICATE KEY UPDATE id=id",
                id, username, encoder.encode(password));
        jdbc.update("INSERT INTO user_store_role(user_id,store_id,role_name) VALUES (?,?,?) ON DUPLICATE KEY UPDATE user_id=user_id",
                id, store, role);
    }

    private void order(long id, long item, String number, long buyer, String product, long amount, Instant now, int days) {
        jdbc.update("INSERT INTO sales_order(id,store_id,buyer_id,order_no,created_at) VALUES (?,1,?,?,?) ON DUPLICATE KEY UPDATE id=id",
                id, buyer, number, Timestamp.from(now.minus(10, ChronoUnit.DAYS)));
        jdbc.update("""
                INSERT INTO sales_order_item(id,order_id,product_name,paid_minor,currency,signed_at)
                VALUES (?,?,?,?,'CNY',?) ON DUPLICATE KEY UPDATE id=id
                """, item, id, product, amount, Timestamp.from(now.minus(days, ChronoUnit.DAYS)));
    }
}
