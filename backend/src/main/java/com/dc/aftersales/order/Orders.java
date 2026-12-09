package com.dc.aftersales.order;

import com.dc.aftersales.common.ApiProblem;
import com.dc.aftersales.identity.Actors;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class Orders {
    public record Item(long id, String productName, long paidMinor, String currency, Instant signedAt) { }
    public record Order(long id, String orderNo, List<Item> items) { }
    public record OwnedItem(Item item, long storeId) { }
    private final OrderMapper mapper;
    private final Actors actors;

    public Orders(OrderMapper mapper, Actors actors) { this.mapper = mapper; this.actors = actors; }

    @Transactional(readOnly = true)
    public Order find(long id, String username) {
        String number = mapper.number(id, actors.id(username));
        if (number == null) throw ApiProblem.missing();
        return new Order(id, number, mapper.items(id));
    }

    public OwnedItem ownedItem(long id, long buyer, boolean lock) {
        OrderMapper.OwnedItemRow row = mapper.ownedItem(id, buyer, lock);
        if (row == null) throw ApiProblem.missing();
        return new OwnedItem(new Item(row.id(), row.productName(), row.paidMinor(), row.currency(), row.signedAt()),
                row.storeId());
    }
}
