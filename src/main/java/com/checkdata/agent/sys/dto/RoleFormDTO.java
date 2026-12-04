package com.checkdata.agent.sys.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 角色新增/编辑表单 DTO。
 */
@Data
public class RoleFormDTO {

    @NotBlank(message = "角色代码不能为空")
    @Size(max = 64, message = "角色代码长度不能超过 64")
    private String code;

    @NotBlank(message = "角色名称不能为空")
    @Size(max = 64, message = "角色名称长度不能超过 64")
    private String name;

    /**
     * 数据范围：ALL / DEPT_AND_SUB / DEPT / SELF
     */
    @NotBlank(message = "数据范围不能为空")
    private String dataScope;

    private Integer sort;

    private String status;
}