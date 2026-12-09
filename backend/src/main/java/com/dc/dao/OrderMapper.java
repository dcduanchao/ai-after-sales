package com.dc.dao;

import com.dc.dto.OrderItemView;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface OrderMapper {


    record OwnedItemRow(long id, String productName, long paidMinor, String currency, Instant signedAt, long storeId) { }

    @Select("SELECT order_no FROM sales_order WHERE id=#{id} AND buyer_id=#{buyer}")
    String number(@Param("id") long id, @Param("buyer") long buyer);

    @Select("SELECT id FROM sales_order WHERE order_no=#{number} AND buyer_id=#{buyer} ORDER BY id LIMIT 2")
    List<Long> idsByNumber(@Param("number") String number, @Param("buyer") long buyer);

    @Select("SELECT id,product_name,paid_minor,currency,signed_at FROM sales_order_item WHERE order_id=#{id} ORDER BY id")
    List<OrderItemView> items(@Param("id") long id);

    @Select("""
            <script>
            SELECT i.id,i.product_name,i.paid_minor,i.currency,i.signed_at,o.store_id
            FROM sales_order_item i JOIN sales_order o ON i.order_id=o.id
            WHERE i.id=#{id} AND o.buyer_id=#{buyer}
            <if test="lock">FOR UPDATE</if>
            </script>
            """)
    OwnedItemRow ownedItem(@Param("id") long id, @Param("buyer") long buyer, @Param("lock") boolean lock);

    @Select("SELECT so.order_no ,soi.* from sales_order so LEFT JOIN sales_order_item soi ON so.id=soi.order_id WHERE so.buyer_id=#{buyer}")
    List<Long> findAllOrder(@Param("buyer")long buyer);


}
