package com.dc.aftersales.service;

import com.dc.aftersales.common.ApiProblem;
import com.dc.aftersales.dao.UserMapper;
import com.dc.aftersales.entity.UserRow;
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
