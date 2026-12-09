package com.dc.dto;

import java.time.Instant;

public record OrderItemView(long id, long orderId,String productName, long paidMinor, String currency, Instant signedAt) { }

