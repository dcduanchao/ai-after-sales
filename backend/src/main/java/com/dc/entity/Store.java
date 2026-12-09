package com.dc.entity;

import java.io.Serializable;
import lombok.Data;

/**
 * 店铺
 * @TableName store
 */
@Data
public class Store implements Serializable {
    /**
     * 店铺主键
     */
    private Long id;

    /**
     * 店铺名称
     */
    private String name;

    private static final long serialVersionUID = 1L;
}