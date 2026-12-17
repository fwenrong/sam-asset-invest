package com.sam.invest.dividend.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.dividend.controller.vo.DividendMethodChangeReqVO;
import com.sam.invest.dividend.dal.dataobject.DividendDetailDO;
import com.sam.invest.dividend.dal.dataobject.DividendMethodChangeDO;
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

    /** 除息日（XD）产品净值扣减校核（验证除息日净值是否已扣减分红额并落库校核结果） */
    java.util.Map<String, Object> verifyExDividendNav(Long planId, boolean strict);

    PageResult<DividendPlanDO> getPlanPage(String status, String keyword, Long productId, int pageNo, int pageSize);

    /** 方案明细 */
    List<DividendDetailDO> getDetails(Long planId);

    /** 提交客户默认分红方式变更单（现金分红 ↔ 红利再投，T+1生效） */
    DividendMethodChangeDO submitMethodChange(DividendMethodChangeReqVO reqVO);

    /** 确认并生效分红方式变更单（回写 holding.dividend_method） */
    void applyMethodChange(Long id);

    /** 撤销待生效分红方式变更单 */
    void cancelMethodChange(Long id);

    /** 分红方式变更单分页 */
    PageResult<DividendMethodChangeDO> getMethodChangePage(Long customerId, Long productId, String status, int pageNo, int pageSize);
}
