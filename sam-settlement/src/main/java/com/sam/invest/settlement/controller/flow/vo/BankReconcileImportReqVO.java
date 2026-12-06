package com.sam.invest.settlement.controller.flow.vo;

import lombok.Data;

import java.time.LocalDate;
import java.util.List;

@Data
public class BankReconcileImportReqVO {

    /** 对账单归属日期（缺省今日） */
    private LocalDate statementDate;

    /** CSV 文本（每行：bankTxnNo,direction,amountFen,ourAccountNo,counterAccountNo,counterAccountName,summary） */
    private String csvContent;

    /** 结构化对账单明细列表（与 csvContent 二选一或合并） */
    private List<RowItem> items;

    @Data
    public static class RowItem {
        private String bankTxnNo;
        private Integer direction;
        private Long bankAmount;
        private String ourAccountNo;
        private String counterAccountNo;
        private String counterAccountName;
        private String txnTime;
        private String summary;
    }
}
