package com.dc.aftersales.identity;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DemoSeedMapper {
    String PENDING_DEMO_ACCOUNTS = """
            WHERE enabled=FALSE AND password_hash='!DEMO_PASSWORD_PENDING!'
              AND ((id=11 AND username='a1') OR (id=12 AND username='a2')
                OR (id=21 AND username='s1') OR (id=22 AND username='s2'))
            """;

    @Select("SELECT COUNT(*) FROM app_user " + PENDING_DEMO_ACCOUNTS)
    int pendingAccountCount();

    @Update("UPDATE app_user SET password_hash=#{hash},enabled=TRUE " + PENDING_DEMO_ACCOUNTS)
    int activateDemoAccounts(@Param("hash") String hash);
}
