package com.dc.aftersales.dto;

import java.util.List;

public record CurrentUser(long id, String username, List<String> roles) {
    public static final String ATTRIBUTE = "afterSalesCurrentUser";
}
