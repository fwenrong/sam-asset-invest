package com.sam.invest.system.controller.user.vo;

import com.sam.invest.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class UserPageReqVO extends PageParam {

    /** 用户名/姓名模糊查询 */
    private String keyword;

    /** 状态：0-启用 1-停用 */
    private Integer status;

    /** 机构编码过滤 */
    private String orgCode;
}
