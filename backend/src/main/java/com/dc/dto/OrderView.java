package com.dc.dto;

import java.util.List;

public record OrderView(long id, String orderNo, List<OrderItemView> items) { }
