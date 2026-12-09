package com.dc.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.io.Serializable;
import lombok.Data;

/**
 * 用户店铺角色
 * @TableName user_store_role
 */
@Data
public class UserStoreRole implements Serializable {
    /**
     * 用户店铺角色自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 用户主键
     */
    private Long userId;

    /**
     * 店铺主键
     */
    private Long storeId;

    /**
     * 角色编码（CUSTOMER 或 STAFF）
     */
    private String roleName;

    private static final long serialVersionUID = 1L;
}
