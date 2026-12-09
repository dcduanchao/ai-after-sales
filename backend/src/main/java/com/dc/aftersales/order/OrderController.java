package com.dc.aftersales.order;

import com.dc.aftersales.identity.AuthService.CurrentUser;
import com.dc.aftersales.identity.RequireRole;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
@RequireRole("CUSTOMER")
public class OrderController {
    private final Orders orders;
    public OrderController(Orders orders) { this.orders = orders; }

    @GetMapping("/{id}")
    Orders.Order find(@PathVariable long id, @RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        return orders.find(id, user.username());
    }
}
