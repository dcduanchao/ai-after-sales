package com.dc.aftersales.service;

import com.dc.aftersales.common.ApiProblem;
import com.dc.aftersales.dao.OrderMapper;
import com.dc.aftersales.dto.OrderItemView;
import com.dc.aftersales.dto.OrderView;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {
    public record OwnedItem(OrderItemView item, long storeId) { }
    private final OrderMapper mapper;
    private final ActorService actors;

    public OrderService(OrderMapper mapper, ActorService actors) { this.mapper = mapper; this.actors = actors; }

    @Transactional(readOnly = true)
    public OrderView find(long id, String username) {
        String number = mapper.number(id, actors.id(username));
        if (number == null) throw ApiProblem.missing();
        return new OrderView(id, number, mapper.items(id));
    }

    @Transactional(readOnly = true)
    public OrderView findByReference(String reference, String username) {
        long buyerId = actors.id(username);
        List<Long> matching = mapper.idsByNumber(reference, buyerId);
        if (matching.size() > 1) throw ApiProblem.conflict("AMBIGUOUS_ORDER_REFERENCE", "订单号重复，请提供订单 ID");
        Long id = matching.isEmpty() ? null : matching.getFirst();
        if (id == null) {
            try {
                id = Long.valueOf(reference);
            } catch (NumberFormatException ignored) {
                throw ApiProblem.missing();
            }
        }
        String number = mapper.number(id, buyerId);
        if (number == null) throw ApiProblem.missing();
        return new OrderView(id, number, mapper.items(id));
    }

    public OwnedItem ownedItem(long id, long buyer, boolean lock) {
        OrderMapper.OwnedItemRow row = mapper.ownedItem(id, buyer, lock);
        if (row == null) throw ApiProblem.missing();
        return new OwnedItem(new OrderItemView(row.id(), row.productName(), row.paidMinor(), row.currency(), row.signedAt()),
                row.storeId());
    }
}
