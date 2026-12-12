package com.sam.invest.dashboard.service.manager;

import com.sam.invest.dashboard.dal.dataobject.ExportRecordDO;
import com.sam.invest.dashboard.dal.mysql.ExportRecordMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 导出中心原子事务 Manager：仅承载审计台账（export_record）最小事务写入。
 */
@Component
@RequiredArgsConstructor
public class ExportCenterManager {

    private final ExportRecordMapper exportRecordMapper;

    @Transactional(rollbackFor = Exception.class)
    public void saveAuditRecordAtomically(ExportRecordDO rec) {
        exportRecordMapper.insert(rec);
    }
}
