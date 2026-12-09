package com.dc.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.io.Serializable;
import lombok.Data;

/**
 * 系统用户
 * @TableName app_user
 */
@Data
public class AppUser implements Serializable {
    /**
     * 用户主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 登录用户名
     */
    private String username;

    /**
     * BCrypt 密码哈希
     */
    private String passwordHash;

    /**
     * 是否允许登录
     */
    private Integer enabled;

    private static final long serialVersionUID = 1L;
}
