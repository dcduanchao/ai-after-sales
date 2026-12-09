package com.dc.aftersales.identity;

import java.time.Instant;
import org.apache.ibatis.annotations.*;

@Mapper
public interface DemoSeedMapper {
    @Insert("INSERT INTO store(id,name) VALUES (1,'店铺 A'),(2,'店铺 B') ON DUPLICATE KEY UPDATE id=id")
    void stores();

    @Insert("INSERT INTO app_user(id,username,password_hash) VALUES (#{id},#{name},#{hash}) ON DUPLICATE KEY UPDATE id=id")
    void user(@Param("id") long id, @Param("name") String name, @Param("hash") String hash);

    @Insert("""
            INSERT INTO user_store_role(user_id,store_id,role_name) VALUES (#{id},#{store},#{role})
            ON DUPLICATE KEY UPDATE user_id=user_id
            """)
    void role(@Param("id") long id, @Param("store") long store, @Param("role") String role);

    @Insert("""
            INSERT INTO sales_order(id,store_id,buyer_id,order_no,created_at) VALUES (#{id},1,#{buyer},#{number},#{time})
            ON DUPLICATE KEY UPDATE id=id
            """)
    void order(@Param("id") long id, @Param("buyer") long buyer, @Param("number") String number, @Param("time") Instant time);

    @Insert("""
            INSERT INTO sales_order_item(id,order_id,product_name,paid_minor,currency,signed_at)
            VALUES (#{id},#{order},#{product},#{amount},'CNY',#{signed}) ON DUPLICATE KEY UPDATE id=id
            """)
    void item(@Param("id") long id, @Param("order") long order, @Param("product") String product,
              @Param("amount") long amount, @Param("signed") Instant signed);
}
