package com.dc.aftersales.identity;

import com.dc.aftersales.common.ApiProblem;
import org.springframework.stereotype.Repository;

@Repository
public class Actors {
    private final UserMapper users;
    public Actors(UserMapper users) { this.users = users; }

    public long id(String username) {
        UserRow user = users.byUsername(username);
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) throw ApiProblem.missing();
        return user.getId();
    }

    public boolean hasStoreRole(long actor, long store, String role) {
        return users.countRole(actor, store, role) > 0;
    }
}
