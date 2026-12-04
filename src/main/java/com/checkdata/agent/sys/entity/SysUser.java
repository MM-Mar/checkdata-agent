package com.checkdata.agent.sys.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.checkdata.agent.common.crypto.PasswordCrypto;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@TableName("sys_user")
public class SysUser implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String username;

    private String password;

    public void setPassword(String password) {
        this.password = PasswordCrypto.encodeIfNeeded(password);
    }

    /**
     * 昵称（展示用）
     */
    private String nickname;

    /**
     * 状态：ACTIVE-正常、DISABLED-禁用
     */
    private String status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}