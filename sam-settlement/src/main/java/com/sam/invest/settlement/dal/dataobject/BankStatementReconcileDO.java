package com.sam.invest.settlement.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 三方银行对账单导入与自动勾兑明细。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("bank_statement_reconcile")
public class BankStatementReconcileDO extends BaseDO {

    private String batchNo;
    private String replayKey;
    private LocalDate statementDate;
    private String bankTxnNo;
    private Integer direction;
    private Long bankAmount;
    private String ourAccountNo;
    private String counterAccountNo;
    private String counterAccountName;
    private LocalDateTime txnTime;
    private String summary;

    private Long billId;
    private String billNo;
    private Long billAmount;
    private Long bankTxnId;

    /** MATCHED / AMOUNT_MISMATCH / BANK_ONLY / SYS_ONLY */
    private String matchStatus;
    private Integer resolved;
    private String resolveRemark;
    private String resolveOperator;
    private LocalDateTime resolveTime;
}
