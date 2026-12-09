package com.dc.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.io.Serializable;
import java.util.Date;
import lombok.Data;

/**
 * 销售订单
 * @TableName sales_order
 */
@Data
public class SalesOrder implements Serializable {
    /**
     * 订单主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 所属店铺主键
     */
    private Long storeId;

    /**
     * 买家用户主键
     */
    private Long buyerId;

    /**
     * 店铺内唯一订单号
     */
    private String orderNo;

    /**
     * 订单创建时间（UTC）
     */
    private Date createdAt;

    private static final long serialVersionUID = 1L;
}
