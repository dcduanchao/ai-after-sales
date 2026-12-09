package com.dc.aftersales.dto;

import java.time.Instant;

public record OrderItemView(long id, String productName, long paidMinor, String currency, Instant signedAt) { }
