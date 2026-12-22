package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 场内股东账户与交易单元（PBU）绑定。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_shareholder_account")
public class ExchangeShareholderAccountDO extends BaseDO {

    /** 客户 ID */
    private Long customerId;

    /** 交易所：SSE / SZSE / BSE */
    private String exchange;

    /** 股东代码 */
    private String shareholderNo;

    /** 交易单元 / 席位号 */
    private String pbuCode;

    /** 指定交易/托管状态：1-已生效 0-未指定 */
    private Integer designatedStatus;

    /** 状态：0-正常 1-冻结 2-销户 */
    private Integer status;

    /** 所属机构 */
    private String orgCode;

    /** 所属财务账套 */
    private String bookCode;

    /** 备注 */
    private String remark;
}
