package com.checkdata.agent.sys.dto;

import com.checkdata.agent.auth.dto.DeptSimpleVO;
import com.checkdata.agent.auth.dto.RoleSimpleVO;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
public class UserVO {

    private Long id;

    private String username;

    @JsonIgnore
    private String password;

    private String nickname;

    private String status;

    private LocalDateTime createdAt;

    private List<RoleSimpleVO> roles = new ArrayList<>();

    private List<DeptSimpleVO> depts = new ArrayList<>();

    private UserProfileVO profile;
}