package com.dc.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dc.common.ApiProblem;
import com.dc.dto.OrderItemView;
import com.dc.dto.OrderView;
import com.dc.entity.SalesOrder;
import com.dc.entity.SalesOrderItem;
import com.dc.mapper.SalesOrderItemMapper;
import com.dc.mapper.SalesOrderMapper;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {
    public record OwnedItem(OrderItemView item, long storeId) { }

    private final SalesOrderMapper orders;
    private final SalesOrderItemMapper items;
    private final ActorService actors;

    public OrderService(SalesOrderMapper orders, SalesOrderItemMapper items, ActorService actors) {
        this.orders = orders;
        this.items = items;
        this.actors = actors;
    }

    @Transactional(readOnly = true)
    public OrderView find(long id, String username) {
        return view(ownedOrder(id, actors.id(username)));
    }

    @Transactional(readOnly = true)
    public OrderView findByReference(String reference, String username) {
        long buyer = actors.id(username);
        List<SalesOrder> matching = orders.selectList(Wrappers.<SalesOrder>lambdaQuery()
                .eq(SalesOrder::getBuyerId, buyer).eq(SalesOrder::getOrderNo, reference)
                .orderByAsc(SalesOrder::getId).last("LIMIT 2"));
        if (matching.size() > 1) throw ApiProblem.conflict("AMBIGUOUS_ORDER_REFERENCE", "订单号重复，请提供订单 ID");
        if (!matching.isEmpty()) return view(matching.getFirst());
        try {
            return view(ownedOrder(Long.parseLong(reference), buyer));
        } catch (NumberFormatException ignored) {
            throw ApiProblem.missing();
        }
    }

    @Transactional(readOnly = true)
    public List<OrderView> findTenOrder(String username) {
        List<SalesOrder> latest = orders.selectList(Wrappers.<SalesOrder>lambdaQuery()
                .eq(SalesOrder::getBuyerId, actors.id(username))
                .orderByDesc(SalesOrder::getCreatedAt, SalesOrder::getId).last("LIMIT 10"));
        if (latest.isEmpty()) return List.of();

        List<Long> ids = latest.stream().map(SalesOrder::getId).toList();
        Map<Long, List<OrderItemView>> grouped = items.selectList(Wrappers.<SalesOrderItem>lambdaQuery()
                        .in(SalesOrderItem::getOrderId, ids).orderByAsc(SalesOrderItem::getId))
                .stream().map(OrderService::itemView).collect(Collectors.groupingBy(OrderItemView::orderId));
        return latest.stream().map(order -> new OrderView(order.getId(), order.getOrderNo(),
                grouped.getOrDefault(order.getId(), List.of()))).toList();
    }

    public OwnedItem ownedItem(long id, long buyer, boolean lock) {
        SalesOrderItemMapper.OwnedItemRow row = items.ownedItem(id, buyer, lock);
        if (row == null) throw ApiProblem.missing();
        return new OwnedItem(new OrderItemView(row.id(), row.orderId(), row.productName(), row.paidMinor(),
                row.currency(), row.signedAt()), row.storeId());
    }

    private SalesOrder ownedOrder(long id, long buyer) {
        SalesOrder order = orders.selectOne(Wrappers.<SalesOrder>lambdaQuery()
                .eq(SalesOrder::getId, id).eq(SalesOrder::getBuyerId, buyer));
        if (order == null) throw ApiProblem.missing();
        return order;
    }

    private OrderView view(SalesOrder order) {
        List<OrderItemView> lines = items.selectList(Wrappers.<SalesOrderItem>lambdaQuery()
                        .eq(SalesOrderItem::getOrderId, order.getId()).orderByAsc(SalesOrderItem::getId))
                .stream().map(OrderService::itemView).toList();
        return new OrderView(order.getId(), order.getOrderNo(), lines);
    }

    private static OrderItemView itemView(SalesOrderItem item) {
        return new OrderItemView(item.getId(), item.getOrderId(), item.getProductName(), item.getPaidMinor(),
                item.getCurrency(), item.getSignedAt() == null ? null : item.getSignedAt().toInstant());
    }
}
