package com.sam.invest.common.pojo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serializable;

/**
 * 通用分页参数。
 */
@Data
public class PageParam implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final int PAGE_NO_DEFAULT = 1;
    public static final int PAGE_SIZE_DEFAULT = 10;
    public static final int PAGE_SIZE_MAX = 200;

    @NotNull(message = "页码不能为空")
    @Min(value = 1, message = "页码最小值为 1")
    private Integer pageNo = PAGE_NO_DEFAULT;

    @NotNull(message = "每页条数不能为空")
    @Min(value = 1, message = "每页条数最小值为 1")
    @Max(value = PAGE_SIZE_MAX, message = "每页条数最大值为 " + PAGE_SIZE_MAX)
    private Integer pageSize = PAGE_SIZE_DEFAULT;
}
