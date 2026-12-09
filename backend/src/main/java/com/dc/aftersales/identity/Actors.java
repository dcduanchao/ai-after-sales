package com.dc.aftersales.identity;

import com.dc.aftersales.common.ApiProblem;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class Actors {
    private final JdbcClient jdbc;
    public Actors(JdbcClient jdbc) { this.jdbc = jdbc; }

    public long id(String username) {
        return jdbc.sql("SELECT id FROM app_user WHERE username=:name AND enabled=true")
                .param("name", username).query(Long.class).optional().orElseThrow(ApiProblem::missing);
    }

    public boolean hasStoreRole(long actor, long store, String role) {
        return jdbc.sql("SELECT COUNT(*) FROM user_store_role WHERE user_id=:actor AND store_id=:store AND role_name=:role")
                .param("actor", actor).param("store", store).param("role", role)
                .query(Long.class).single() > 0;
    }
}
