package com.sam.invest.dividend.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import com.sam.invest.dividend.dal.mysql.DividendPlanMapper;
import com.sam.invest.dividend.service.manager.DividendManager;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.ta.service.port.OfdDividendParamPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.List;

/**
 * 中登 OFD 06 分红参数报盘端口实现。
 */
@Service
@RequiredArgsConstructor
public class OfdDividendParamPortImpl implements OfdDividendParamPort {

    private final DividendPlanMapper planMapper;
    private final DividendManager dividendManager;
    private final ProductService productService;
    private final SerialService serialService;

    @Override
    public List<DividendParamRecord> listDividendParams(LocalDate bizDate, Long productId) {
        List<DividendPlanDO> plans = planMapper.selectList(new LambdaQueryWrapper<DividendPlanDO>()
                .eq(productId != null, DividendPlanDO::getProductId, productId)
                .and(bizDate != null, w -> w
                        .eq(DividendPlanDO::getRecordDate, bizDate)
                        .or().eq(DividendPlanDO::getExNavDate, bizDate)
                        .or().eq(DividendPlanDO::getPayDate, bizDate))
                .orderByDesc(DividendPlanDO::getId)
                .last("LIMIT 500"));
        return plans.stream()
                .map(p -> new DividendParamRecord(
                        p.getPlanNo(),
                        p.getProductCode(),
                        p.getRecordDate(),
                        p.getExNavDate(),
                        p.getPayDate(),
                        p.getDividendPerUnit(),
                        p.getMethod(),
                        p.getStatus()))
                .toList();
    }

    @Override
    public String upsertDividendPlanFromOfd(DividendParamRecord record, String operator) {
        if (record == null || !StringUtils.hasText(record.productCode())) {
            throw new ServiceException(400, "OFD 06 分红参数缺少产品代码");
        }
        ProductDO product = productService.findByProductCode(record.productCode());
        if (product == null) {
            throw new ServiceException(404, "OFD 06 产品代码不存在：" + record.productCode());
        }
        if (record.dividendPerUnit() == null || record.dividendPerUnit().signum() <= 0) {
            throw new ServiceException(400, "OFD 06 每份额分红金额必须大于 0");
        }
        String planNo = StringUtils.hasText(record.planNo()) ? record.planNo().trim() : nextPlanNo();
        String status = normalizeStatus(record.status());

        DividendPlanDO plan = new DividendPlanDO();
        plan.setPlanNo(planNo);
        plan.setProductId(product.getId());
        plan.setProductCode(product.getProductCode());
        plan.setProductName(product.getName());
        plan.setRecordDate(record.recordDate() != null ? record.recordDate() : LocalDate.now());
        plan.setExNavDate(record.exNavDate() != null ? record.exNavDate() : plan.getRecordDate());
        plan.setPayDate(record.payDate() != null ? record.payDate() : plan.getExNavDate().plusDays(1));
        plan.setDividendPerUnit(record.dividendPerUnit());
        plan.setMethod(record.method() != null ? record.method() : 0);
        plan.setStatus(status);
        plan.setRemark("OFD 06 参数报文下发导入");
        plan.setCreator(operator);
        plan.setUpdater(operator);
        return dividendManager.upsertPlanFromOfdAtomically(plan, operator);
    }

    private String nextPlanNo() {
        String fhKey = serialService.dateKey("FH");
        return fhKey + serialService.nextFormatted(fhKey, 5);
    }

    private static String normalizeStatus(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "ANNOUNCED";
        }
        String upper = raw.trim().toUpperCase();
        if ("DRAFT".equals(upper) || "ANNOUNCED".equals(upper)) {
            return upper;
        }
        return "ANNOUNCED";
    }
}
