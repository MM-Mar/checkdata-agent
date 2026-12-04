package com.checkdata.agent.sys.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 部门新增/编辑表单 DTO。
 */
@Data
public class DeptFormDTO {

    @NotBlank(message = "部门名称不能为空")
    @Size(max = 100, message = "部门名称长度不能超过 100")
    private String name;

    /**
     * 父部门 ID，顶级部门为 0。
     */
    private Long parentId;

    private Integer sort;

    private String status;
}