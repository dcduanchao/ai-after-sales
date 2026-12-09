package com.dc.aftersales.dto;

public record RefundEligibility(boolean eligible, String reason, long amountMinor, String currency, String ruleVersion) { }
