package com.sam.invest.dividend.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.dividend.dal.dataobject.DividendDetailDO;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;

import java.util.List;

/**
 * 分红服务。
 */
public interface DividendService {

    DividendPlanDO createPlan(DividendPlanDO plan);

    /** 预案 → 已公告 */
    void announce(Long planId);

    /** 已公告 → 明细已生成（扫描登记日持仓，现金/再投折算） */
    void generateDetails(Long planId);

    /** 明细已生成 → 已发放（现金生成返款单；再投写 TA 确认并加持仓） */
    void pay(Long planId);

    PageResult<DividendPlanDO> getPlanPage(String status, String keyword, Long productId, int pageNo, int pageSize);

    /** 方案明细 */
    List<DividendDetailDO> getDetails(Long planId);
}
