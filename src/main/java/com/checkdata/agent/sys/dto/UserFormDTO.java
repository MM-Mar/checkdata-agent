package com.checkdata.agent.sys.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class UserFormDTO {

    @NotBlank(message = "用户名不能为空")
    @Size(min = 3, max = 64, message = "用户名长度 3-64 位")
    @Pattern(regexp = "^[a-zA-Z0-9_]+$", message = "用户名只能包含字母、数字和下划线")
    private String username;

    @NotBlank(message = "密码不能为空")
    @Size(min = 8, max = 128, message = "密码长度 8-128 位")
    private String password;

    @Size(max = 64, message = "昵称长度不能超过 64 位")
    private String nickname;

    private String status;

    private List<Long> roleIds = new ArrayList<>();

    private List<Long> deptIds = new ArrayList<>();

    private UserProfileVO profile;
}