package com.dc.mapper;

import com.dc.entity.SalesOrderItem;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import java.time.Instant;
import org.apache.ibatis.annotations.*;

/**
* @author duan
* @description 针对表【sales_order_item(销售订单明细)】的数据库操作Mapper
* @createDate 2026-12-09 17:29:52
* @Entity com.dc.entity.SalesOrderItem
*/
public interface SalesOrderItemMapper extends BaseMapper<SalesOrderItem> {
    record OwnedItemRow(long id, long orderId, String productName, long paidMinor, String currency, Instant signedAt, long storeId) { }

    @Select("""
            <script>
            SELECT i.id,i.order_id,i.product_name,i.paid_minor,i.currency,i.signed_at,o.store_id
            FROM sales_order_item i JOIN sales_order o ON i.order_id=o.id
            WHERE i.id=#{id} AND o.buyer_id=#{buyer}
            <if test="lock">FOR UPDATE</if>
            </script>
            """)
    OwnedItemRow ownedItem(@Param("id") long id, @Param("buyer") long buyer, @Param("lock") boolean lock);
}
