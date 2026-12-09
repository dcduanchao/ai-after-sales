package com.dc.aftersales.controller;

import com.dc.aftersales.dto.CurrentUser;
import com.dc.aftersales.dto.OrderView;
import com.dc.aftersales.security.RequireRole;
import com.dc.aftersales.service.OrderService;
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
    public OrderController(OrderService orders) { this.orders = orders; }

    @GetMapping("/{id}")
    OrderView find(@PathVariable long id, @RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        return orders.find(id, user.username());
    }
}
