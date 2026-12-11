package com.sam.invest.settlement.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("bank_gateway_channel")
public class BankGatewayChannelDO extends BaseDO {

    private String channelCode;

    private String channelName;

    /** MOCK / OFFLINE_FLOW / HTTP_REST */
    private String providerType;

    /** CMB / ICBC / ALIPAY 或 null 表示通用 */
    private String bankCode;

    /** ALL / WITHHOLD / PAYOUT / RECHARGE / WITHDRAW / VERIFY4 */
    private String supportBiz;

    /** 0-同步即时 1-异步二阶段 PROCESSING */
    private Integer asyncMode;

    private String endpointUrl;

    private String merchantId;

    /** NONE / HMAC_SHA256 / RSA2 */
    private String signType;

    private Integer priority;

    /** 对账单拉取相对路径（默认 /statements） */
    private String statementPath;

    /** 0-停用 1-启用 */
    private Integer enabled;

    private String remark;
}
