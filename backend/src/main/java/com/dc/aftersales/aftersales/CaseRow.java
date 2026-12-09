package com.dc.aftersales.aftersales;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

@TableName("after_sale_case")
public class CaseRow {
    @TableId(type = IdType.AUTO)
    private Long id;
    private long orderItemId;
    private long storeId;
    private long buyerId;
    private String reasonCode;
    private String remark;
    private String status;
    private long amountMinor;
    private String currency;
    private String ruleVersion;
    private Instant createdAt;

    public CaseRow(long orderItemId, long storeId, long buyerId, String reasonCode, String remark,
                   long amountMinor, String currency, String ruleVersion, Instant createdAt) {
        this.orderItemId = orderItemId;
        this.storeId = storeId;
        this.buyerId = buyerId;
        this.reasonCode = reasonCode;
        this.remark = remark;
        this.status = "SUBMITTED";
        this.amountMinor = amountMinor;
        this.currency = currency;
        this.ruleVersion = ruleVersion;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
}
