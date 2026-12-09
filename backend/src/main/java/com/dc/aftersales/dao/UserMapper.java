package com.dc.aftersales.dao;

import com.dc.aftersales.entity.UserRow;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface UserMapper extends BaseMapper<UserRow> {
    default UserRow byUsername(String username) {
        return selectOne(new LambdaQueryWrapper<UserRow>().eq(UserRow::getUsername, username));
    }

    @Select("SELECT DISTINCT role_name FROM user_store_role WHERE user_id=#{id} ORDER BY role_name")
    List<String> roles(@Param("id") long id);

    @Select("""
            SELECT COUNT(*) FROM user_store_role
            WHERE user_id=#{actor} AND store_id=#{store} AND role_name=#{role}
            """)
    long countRole(@Param("actor") long actor, @Param("store") long store, @Param("role") String role);
}
