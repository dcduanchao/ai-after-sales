package com.dc.mapper;

import com.dc.entity.AppUser;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

/**
* @author duan
* @description 针对表【app_user(系统用户)】的数据库操作Mapper
* @createDate 2026-12-09 17:29:52
* @Entity com.dc.entity.AppUser
*/
public interface AppUserMapper extends BaseMapper<AppUser> {
    default AppUser byUsername(String username) {
        return selectOne(Wrappers.<AppUser>lambdaQuery().eq(AppUser::getUsername, username));
    }
}
