package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.dao.OrderMapper;
import com.dc.dto.OrderItemView;
import com.dc.dto.OrderView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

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

    @Transactional(readOnly = true)
    public List<OrderView> findTenOrder(String username) {
        long buyerId = actors.id(username);


        List<Long> tenOrder = mapper.findTenOrder(buyerId);
        if(CollectionUtils.isEmpty(tenOrder)){
            throw ApiProblem.missing();
        }
        List<OrderItemView> orderItemViews = mapper.itemsOeders(tenOrder);
        Map<Long, List<OrderItemView>> collect = orderItemViews.stream().collect(Collectors.groupingBy(OrderItemView::orderId));
        List<OrderView> orderViews = new ArrayList<>();
        for (Long l : tenOrder) {
            List<OrderItemView> orderItemViews1 = collect.get(l);
            if(CollectionUtils.isEmpty(orderItemViews1)){
                continue;
            }
            OrderView view = new OrderView(l);
        }

    }

    public OwnedItem ownedItem(long id, long buyer, boolean lock) {
        OrderMapper.OwnedItemRow row = mapper.ownedItem(id, buyer, lock);
        if (row == null) throw ApiProblem.missing();
        return new OwnedItem(new OrderItemView(row.id(), row.productName(), row.paidMinor(), row.currency(), row.signedAt()),
                row.storeId());
    }
}
