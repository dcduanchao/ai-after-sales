package com.dc.aftersales.order;

import java.security.Principal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {
    private final Orders orders;
    public OrderController(Orders orders) { this.orders = orders; }

    @GetMapping("/{id}")
    Orders.Order find(@PathVariable long id, Principal principal) {
        return orders.find(id, principal.getName());
    }
}
