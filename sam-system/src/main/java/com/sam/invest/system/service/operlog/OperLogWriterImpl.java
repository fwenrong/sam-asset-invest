package com.sam.invest.system.service.operlog;

import com.sam.invest.common.operlog.OperLogRecord;
import com.sam.invest.common.operlog.OperLogWriter;
import com.sam.invest.system.dal.dataobject.SysOperLogDO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.mysql.SysUserMapper;
import com.sam.invest.system.service.manager.SystemAdminManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 操作审计日志落库实现：前置参数组装在事务外，通过 SystemAdminManager REQUIRES_NEW 独立落库。
 */
@Service
@RequiredArgsConstructor
public class OperLogWriterImpl implements OperLogWriter {

    private final SysUserMapper userMapper;
    private final SystemAdminManager systemAdminManager;

    @Override
    public void write(OperLogRecord record) {
        String username = record.username();
        if (!StringUtils.hasText(username) && record.userId() != null) {
            SysUserDO user = userMapper.selectById(record.userId());
            username = user != null ? user.getUsername() : String.valueOf(record.userId());
        }
        SysOperLogDO entity = new SysOperLogDO();
        entity.setUserId(record.userId());
        entity.setUsername(truncate(username, 30));
        entity.setModule(truncate(record.module(), 30));
        entity.setOperation(truncate(record.operation(), 50));
        entity.setMethod(truncate(record.method(), 200));
        entity.setParams(record.params());
        entity.setBeforeValue(record.beforeValue());
        entity.setAfterValue(record.afterValue());
        entity.setResultCode(record.resultCode());
        entity.setIp(truncate(record.ip(), 50));
        entity.setDurationMs(record.durationMs());
        entity.setCreateTime(record.createTime());
        systemAdminManager.insertOperLogNewTx(entity);
    }

    private String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
