package com.dc.controller;

import com.dc.dto.CurrentUser;
import com.dc.dto.OrderView;
import com.dc.security.RequireRole;
import com.dc.service.OrderService;
import com.dc.service.ShipmentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
@RequireRole("CUSTOMER")
public class OrderController {
    private final OrderService orders;
    private final ShipmentService shipments;

    public OrderController(OrderService orders, ShipmentService shipments) {
        this.orders = orders;
        this.shipments = shipments;
    }

    @GetMapping("/{id}")
    OrderView find(@PathVariable long id, @RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        return orders.find(id, user.username());
    }
    @GetMapping("/{id}/shipment")
    ShipmentService.Shipment shipment(@PathVariable long id, @RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        return shipments.find(id, user.username());
    }
}
