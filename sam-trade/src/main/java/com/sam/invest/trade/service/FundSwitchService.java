package com.sam.invest.trade.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.trade.controller.vo.SwitchCreateReqVO;
import com.sam.invest.trade.controller.vo.SwitchPreviewRespVO;
import com.sam.invest.trade.dal.dataobject.FundSwitchOrderDO;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 基金转换服务。
 */
public interface FundSwitchService {

    SwitchPreviewRespVO previewSwitch(SwitchCreateReqVO reqVO);

    FundSwitchOrderDO createSwitch(SwitchCreateReqVO reqVO);

    void cancelSwitch(Long id, String reason);

    PageResult<FundSwitchOrderDO> getSwitchPage(Long customerId, String status, String keyword, int pageNo, int pageSize);

    FundSwitchOrderDO getValidSwitch(Long id);

    List<FundSwitchOrderDO> findPendingSwitchesAfterId(Long afterId, int limit);

    void markConfirmed(Long switchId, LocalDate confirmDate, BigDecimal fromNav, BigDecimal toNav,
                       Long outAmount, Long outFee, Long inFee, Long inNetAmount,
                       BigDecimal inShares, String feeRemark, String operator);

    void updateConfirmForNavCorrection(Long switchId, BigDecimal fromNav, BigDecimal toNav,
                                       Long outAmount, Long outFee, Long inFee, Long inNetAmount,
                                       BigDecimal inShares, String feeRemark, String operator);
}
