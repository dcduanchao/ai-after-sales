package com.dc.aftersales.dto;

public record RefundReceipt(String reference, long amountMinor, String currency) {
    public boolean matches(long amount, String code) {
        return amountMinor == amount && currency.equals(code);
    }
}
