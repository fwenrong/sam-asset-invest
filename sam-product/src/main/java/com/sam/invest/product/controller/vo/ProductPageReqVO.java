package com.sam.invest.product.controller.vo;

import com.sam.invest.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class ProductPageReqVO extends PageParam {

    /** 产品名称 / 代码 模糊查询 */
    private String keyword;

    /** 类型：0-股票型 1-债券型 2-混合型 3-货币型 4-指数型 5-QDII */
    private Integer type;

    /** 状态：0-正常 1-暂停申购 2-清算中 */
    private Integer status;
}
