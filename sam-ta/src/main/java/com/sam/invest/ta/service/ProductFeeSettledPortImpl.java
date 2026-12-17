package com.sam.invest.ta.service;

import com.sam.invest.settlement.service.port.ProductFeeSettledPort;
import com.sam.invest.ta.service.manager.TaManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 产品费用划付核销端口实现（供 sam-settlement 在返款完成时自动将费用台账核销为 SETTLED）。
 */
@Service
@RequiredArgsConstructor
public class ProductFeeSettledPortImpl implements ProductFeeSettledPort {

    private final TaManager taManager;

    @Override
    public void markFeeAccrualsSettled(String billNo, String feeBatchNo, String operator) {
        taManager.markFeeAccrualsSettledAtomically(billNo, operator);
    }

    @Override
    public int revertFeeAccrualsFromBounce(String billNo, String operator) {
        return taManager.revertFeeAccrualsFromBounceAtomically(billNo, operator);
    }
}
