package com.sam.invest.trade.service.manager;

import com.sam.invest.trade.dal.dataobject.FundSwitchOrderDO;
import com.sam.invest.trade.dal.mysql.FundSwitchOrderMapper;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FundSwitchManagerTest {

    @Test
    void createSwitchAtomicallyReturnsExistingOrderOnDuplicateKeyWithoutFreezingHolding() {
        FundSwitchOrderMapper mapper = mock(FundSwitchOrderMapper.class);
        TradeHoldingPort holdingPort = mock(TradeHoldingPort.class);
        FundSwitchManager manager = new FundSwitchManager(mapper, holdingPort);

        FundSwitchOrderDO req = new FundSwitchOrderDO();
        req.setCustomerId(1L);
        req.setFromProductId(2L);
        req.setToProductId(3L);
        req.setSwitchShares(new BigDecimal("100.00"));
        req.setClientReqId("dup-sw-key");

        FundSwitchOrderDO existing = new FundSwitchOrderDO();
        existing.setId(99L);
        existing.setSwitchNo("ZH26121800000099");

        when(mapper.insert(any(FundSwitchOrderDO.class))).thenThrow(new DuplicateKeyException("dup"));
        when(mapper.selectByClientReqId("dup-sw-key")).thenReturn(existing);

        FundSwitchOrderDO out = manager.createSwitchAtomically(
                req, 0, BigDecimal.ZERO, BigDecimal.ZERO, "dup-sw-key");

        assertSame(existing, out);
        verify(holdingPort, never()).freezeForRedeem(any(), any(), any(), any(), any());
        verify(holdingPort, never()).freezeFullAvailableForRedeem(any(), any());
    }
}
