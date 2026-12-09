package com.dc.mapper;

import com.dc.entity.UserStoreRole;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import java.util.List;
import org.apache.ibatis.annotations.*;

/**
* @author duan
* @description 针对表【user_store_role(用户店铺角色)】的数据库操作Mapper
* @createDate 2026-12-09 17:29:52
* @Entity com.dc.entity.UserStoreRole
*/
public interface UserStoreRoleMapper extends BaseMapper<UserStoreRole> {
    @Select("SELECT DISTINCT role_name FROM user_store_role WHERE user_id=#{id} ORDER BY role_name")
    List<String> roles(@Param("id") long id);

    @Select("""
            SELECT COUNT(*) FROM user_store_role
            WHERE user_id=#{actor} AND store_id=#{store} AND role_name=#{role}
            """)
    long countRole(@Param("actor") long actor, @Param("store") long store, @Param("role") String role);
}
