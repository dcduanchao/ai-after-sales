package com.dc.aftersales.dto;

public record AfterSaleCaseView(long id, String status, long version, long orderItemId, long amountMinor, String currency,
        String refundNo, String decisionReason) { }
