package com.sam.invest.system.service;

import com.sam.invest.system.controller.bank.vo.BankBranchVO;
import com.sam.invest.system.controller.bank.vo.BankHeadVO;

import java.util.List;

/**
 * 银行联行号基础数据服务：总行/分支模糊查询、增量同步（下载/导入）。
 */
public interface BankBranchService {

    /** 当前有效联行号数量（启动引导判断用） */
    long count();

    /** 总行/法人机构模糊查询（开户行下拉一级） */
    List<BankHeadVO> listHeads(String keyword, int limit);

    /** 指定总行下的分支/网点模糊查询（开户行下拉二级，可跳过只选总行） */
    List<BankBranchVO> listBranches(String headBankNo, String keyword, int limit);

    /** 从配置地址下载联行号文件并增量同步（定时任务/启动引导） */
    String syncFromUrl(String triggerType);

    /** 导入同格式文本（首行 NIBS 版本 + 联行号+机构名行），增量同步 */
    String importText(String content, String triggerType);
}
