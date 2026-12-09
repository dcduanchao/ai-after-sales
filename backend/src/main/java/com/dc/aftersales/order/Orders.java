package com.dc.aftersales.order;

import com.dc.aftersales.common.ApiProblem;
import com.dc.aftersales.identity.Actors;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class Orders {
    public record Item(long id, String productName, long paidMinor, String currency, Instant signedAt) { }
    public record Order(long id, String orderNo, List<Item> items) { }
    public record OwnedItem(Item item, long storeId) { }
    private final JdbcClient jdbc;
    private final Actors actors;

    public Orders(JdbcClient jdbc, Actors actors) { this.jdbc = jdbc; this.actors = actors; }

    @Transactional(readOnly = true)
    public Order find(long id, String username) {
        long buyer = actors.id(username);
        String number = jdbc.sql("SELECT order_no FROM sales_order WHERE id=:id AND buyer_id=:buyer")
                .param("id", id).param("buyer", buyer).query(String.class).optional().orElseThrow(ApiProblem::missing);
        List<Item> items = jdbc.sql("SELECT * FROM sales_order_item WHERE order_id=:id ORDER BY id")
                .param("id", id).query((rs, row) -> item(rs)).list();
        return new Order(id, number, items);
    }

    public OwnedItem ownedItem(long id, long buyer, boolean lock) {
        return jdbc.sql("""
                SELECT i.*,o.store_id FROM sales_order_item i JOIN sales_order o ON i.order_id=o.id
                WHERE i.id=:id AND o.buyer_id=:buyer
                """ + (lock ? " FOR UPDATE" : ""))
                .param("id", id).param("buyer", buyer)
                .query((rs, row) -> new OwnedItem(item(rs), rs.getLong("store_id")))
                .optional().orElseThrow(ApiProblem::missing);
    }

    private static Item item(ResultSet rs) throws SQLException {
        Timestamp signed = rs.getTimestamp("signed_at");
        return new Item(rs.getLong("id"), rs.getString("product_name"), rs.getLong("paid_minor"),
                rs.getString("currency"), signed == null ? null : signed.toInstant());
    }
}
