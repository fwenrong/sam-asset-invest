package com.sam.invest.settlement.controller.flow.vo;

import com.sam.invest.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class FlowPageReqVO extends PageParam {

    /** 方向：0-入金 1-出金 */
    private Integer direction;

    /** 匹配状态：UNMATCHED-待匹配 MATCHED-已匹配 */
    private String status;

    /** 流水号/本方账户/对方账户/对方户名 模糊查询 */
    private String keyword;
}
