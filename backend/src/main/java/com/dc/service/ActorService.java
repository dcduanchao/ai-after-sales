package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.dao.UserMapper;
import org.springframework.stereotype.Service;

@Service
public class ActorService {
    private final UserMapper users;
    public ActorService(UserMapper users) { this.users = users; }

    public long id(String username) {
        UserRow user = users.byUsername(username);
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) throw ApiProblem.missing();
        return user.getId();
    }

    public boolean hasStoreRole(long actor, long store, String role) {
        return users.countRole(actor, store, role) > 0;
    }
}
