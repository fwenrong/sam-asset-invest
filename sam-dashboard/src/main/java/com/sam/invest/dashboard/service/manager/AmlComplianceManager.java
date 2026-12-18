package com.sam.invest.dashboard.service.manager;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.dashboard.dal.dataobject.AmlReportRecordDO;
import com.sam.invest.dashboard.dal.dataobject.FundAccountAnomalyDO;
import com.sam.invest.dashboard.dal.mysql.AmlReportRecordMapper;
import com.sam.invest.dashboard.dal.mysql.FundAccountAnomalyMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 资金账户异常监控与反洗钱监管报送最小原子事务 Manager。
 */
@Component
@RequiredArgsConstructor
public class AmlComplianceManager {

    private final FundAccountAnomalyMapper anomalyMapper;
    private final AmlReportRecordMapper amlReportMapper;

    @Transactional(rollbackFor = Exception.class)
    public FundAccountAnomalyDO insertAnomalyIfAbsent(FundAccountAnomalyDO rec) {
        FundAccountAnomalyDO existing = anomalyMapper.selectOne(
                new LambdaQueryWrapper<FundAccountAnomalyDO>()
                        .eq(FundAccountAnomalyDO::getDedupKey, rec.getDedupKey())
                        .last("LIMIT 1"));
        if (existing != null) {
            return null;
        }
        try {
            anomalyMapper.insert(rec);
            return rec;
        } catch (DuplicateKeyException ex) {
            return null;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void bindAlertNo(Long anomalyId, String alertNo) {
        if (anomalyId == null || !StringUtils.hasText(alertNo)) {
            return;
        }
        anomalyMapper.update(null, new LambdaUpdateWrapper<FundAccountAnomalyDO>()
                .eq(FundAccountAnomalyDO::getId, anomalyId)
                .set(FundAccountAnomalyDO::getRelatedAlertNo, alertNo));
    }

    @Transactional(rollbackFor = Exception.class)
    public void bindAmlReportNo(Long anomalyId, String reportNo) {
        if (anomalyId == null || !StringUtils.hasText(reportNo)) {
            return;
        }
        anomalyMapper.update(null, new LambdaUpdateWrapper<FundAccountAnomalyDO>()
                .eq(FundAccountAnomalyDO::getId, anomalyId)
                .isNull(FundAccountAnomalyDO::getRelatedAmlReportNo)
                .set(FundAccountAnomalyDO::getRelatedAmlReportNo, reportNo));
    }

    @Transactional(rollbackFor = Exception.class)
    public FundAccountAnomalyDO updateAnomalyStatusAtomically(Long id, List<String> allowedFromStatuses,
                                                              String targetStatus, String relatedAmlReportNo,
                                                              String operator, String remark) {
        int rows = anomalyMapper.update(null, new LambdaUpdateWrapper<FundAccountAnomalyDO>()
                .eq(FundAccountAnomalyDO::getId, id)
                .in(FundAccountAnomalyDO::getStatus, allowedFromStatuses)
                .set(FundAccountAnomalyDO::getStatus, targetStatus)
                .set(StringUtils.hasText(relatedAmlReportNo),
                        FundAccountAnomalyDO::getRelatedAmlReportNo, relatedAmlReportNo)
                .set(FundAccountAnomalyDO::getHandledBy, operator)
                .set(FundAccountAnomalyDO::getHandledTime, LocalDateTime.now())
                .set(FundAccountAnomalyDO::getHandleRemark, remark));
        if (rows == 0) {
            throw new ServiceException(1_010_001_002, "资金账户异常状态已变更或已终结，请刷新后重试");
        }
        return anomalyMapper.selectById(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public AmlReportRecordDO saveOrReturnExistingAmlReport(AmlReportRecordDO rec) {
        AmlReportRecordDO existing = amlReportMapper.selectOne(
                new LambdaQueryWrapper<AmlReportRecordDO>()
                        .eq(AmlReportRecordDO::getBookCode, rec.getBookCode())
                        .eq(AmlReportRecordDO::getReportDate, rec.getReportDate())
                        .eq(AmlReportRecordDO::getReportType, rec.getReportType())
                        .eq(AmlReportRecordDO::getCustomerId, rec.getCustomerId())
                        .eq(AmlReportRecordDO::getFeatureCode, rec.getFeatureCode())
                        .last("LIMIT 1"));
        if (existing != null) {
            return null;
        }
        try {
            amlReportMapper.insert(rec);
            return rec;
        } catch (DuplicateKeyException ex) {
            return null;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public AmlReportRecordDO insertDirectAmlReport(AmlReportRecordDO rec) {
        amlReportMapper.insert(rec);
        return rec;
    }

    @Transactional(rollbackFor = Exception.class)
    public void markAmlExportedAtomically(List<Long> ids, String exportNo, String xmlContent, String xmlSha256) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        for (Long id : ids) {
            amlReportMapper.update(null, new LambdaUpdateWrapper<AmlReportRecordDO>()
                    .eq(AmlReportRecordDO::getId, id)
                    .eq(AmlReportRecordDO::getStatus, "DRAFT")
                    .set(AmlReportRecordDO::getStatus, "EXPORTED")
                    .set(AmlReportRecordDO::getExportNo, exportNo)
                    .set(StringUtils.hasText(xmlContent), AmlReportRecordDO::getXmlContent, xmlContent)
                    .set(StringUtils.hasText(xmlSha256), AmlReportRecordDO::getXmlSha256, xmlSha256));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public AmlReportRecordDO markAmlSubmittedAtomically(Long id, String receiptNo, String operator) {
        int rows = amlReportMapper.update(null, new LambdaUpdateWrapper<AmlReportRecordDO>()
                .eq(AmlReportRecordDO::getId, id)
                .in(AmlReportRecordDO::getStatus, List.of("DRAFT", "EXPORTED"))
                .set(AmlReportRecordDO::getStatus, "SUBMITTED")
                .set(AmlReportRecordDO::getPbocReceiptNo, receiptNo)
                .set(AmlReportRecordDO::getSubmittedBy, operator)
                .set(AmlReportRecordDO::getSubmittedTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new ServiceException(1_010_002_002, "AML 报送记录当前状态不允许确认提交");
        }
        return amlReportMapper.selectById(id);
    }
}
