package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.entity.AppUser;
import com.dc.mapper.AppUserMapper;
import com.dc.mapper.UserStoreRoleMapper;
import org.springframework.stereotype.Service;

@Service
public class ActorService {
    private final AppUserMapper users;
    private final UserStoreRoleMapper roles;
    public ActorService(AppUserMapper users, UserStoreRoleMapper roles) {
        this.users = users;
        this.roles = roles;
    }

    public long id(String username) {
        AppUser user = users.byUsername(username);
        if (user == null || !Integer.valueOf(1).equals(user.getEnabled())) throw ApiProblem.missing();
        return user.getId();
    }

    public boolean hasStoreRole(long actor, long store, String role) {
        return roles.countRole(actor, store, role) > 0;
    }
}
