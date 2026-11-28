package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 银行联行号（CNAPS）基础数据。
 *
 * <p>来源：广发银行网银联行号文件（GBK 全量快照，每日凌晨 2 点增量同步）。
 * 总行/法人机构行（is_head=1）作为开户行下拉的一级数据源，
 * 分支按「行别（bank_code）+ 总行简称前缀」归属到对应总行。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("bank_branch")
public class BankBranchDO extends BaseDO {

    /** 联行号（12 位，特殊总行为 4 位） */
    private String bankNo;

    /** 机构全称 */
    private String bankName;

    /** 银行编码（联行号前 3 位，行别） */
    private String bankCode;

    /** 城市区域码（联行号 4-7 位） */
    private String cityCode;

    /** 是否法人总行/独立机构（总行下拉数据源） */
    private Integer isHead;

    /** 法人简称（总行行：去除法人后缀，分支按此前缀归属） */
    private String shortName;

    /** 0-有效 1-停用（增量同步中被移除） */
    private Integer status;

    /** 数据版本（NIBS 序列） */
    private String sourceVersion;
}
