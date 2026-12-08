package com.yigongbao.module.basic.bodyPart.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 更新部位 DTO
 *
 * @author hanjor
 * @date 2026-03-23
 */
@Data
public class UpdateBodyPartDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 部位名称
     */
    @NotBlank(message = "部位名称不能为空")
    @Size(max = 100, message = "部位名称长度不能超过100")
    private String name;

    /**
     * 排序
     */
    private Integer sort;

    /**
     * 状态（0=禁用，1=正常）
     */
    private Integer status;

    /**
     * 备注说明
     */
    private String remark;

    /**
     * 范围值（JSON 字符串）
     */
    private String scope;

    /** 此部位允许的项目分类编码，更新时省略保留现有配置，传空数组清空。 */
    private List<@NotBlank @Size(max = 20) String> allowedCategoryCodes;
}
