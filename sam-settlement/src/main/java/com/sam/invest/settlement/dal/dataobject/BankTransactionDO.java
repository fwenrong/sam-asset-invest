package com.sam.invest.settlement.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 银行流水（缴款/返款对账）。
 *
 * <p>来源：人工登记（manual）或划款通道回执自动落库；出金流水按
 * 「金额 + 本方账户（产品专户）」自动匹配 TRANSFERRED 返款单，匹配即确认到账；
 * 匹配不上转人工匹配。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("bank_transaction")
public class BankTransactionDO extends BaseDO {

    /** 银行流水号 */
    private String txnNo;

    /** 方向：0-入金 1-出金 */
    private Integer direction;

    /** 金额（分） */
    private Long amount;

    /** 本方账户账号（产品侧：募集户/专户；流水匹配键） */
    private String accountNo;

    /** 对方账户账号（客户侧） */
    private String counterAccountNo;

    /** 对方户名 */
    private String counterAccountName;

    /** 关联产品 ID */
    private Long productId;

    /** 摘要 */
    private String summary;

    /** 交易时间 */
    private LocalDateTime txnTime;

    /** 来源：manual-人工登记 / 通道名 */
    private String channel;

    /** 匹配状态：UNMATCHED-待匹配 MATCHED-已匹配 */
    private String status;

    /** 匹配到的清算单据 ID */
    private Long billId;

    /** 匹配时间 */
    private LocalDateTime matchedTime;

    /** 独立财务账套编码 */
    private String bookCode;
}
