package com.sam.invest.system.service.operlog;

import com.sam.invest.common.operlog.OperLogRecord;
import com.sam.invest.common.operlog.OperLogWriter;
import com.sam.invest.system.dal.dataobject.SysOperLogDO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.mysql.SysOperLogMapper;
import com.sam.invest.system.dal.mysql.SysUserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/**
 * 操作审计日志落库实现：强制 PROPAGATION_REQUIRES_NEW 独立事务，确保异常操作也能独立留痕。
 */
@Service
public class OperLogWriterImpl implements OperLogWriter {

    private final SysOperLogMapper operLogMapper;
    private final SysUserMapper userMapper;
    private final TransactionTemplate requiresNewTx;

    public OperLogWriterImpl(SysOperLogMapper operLogMapper,
                             SysUserMapper userMapper,
                             PlatformTransactionManager transactionManager) {
        this.operLogMapper = operLogMapper;
        this.userMapper = userMapper;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = template;
    }

    @Override
    public void write(OperLogRecord record) {
        requiresNewTx.executeWithoutResult(status -> {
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
            operLogMapper.insert(entity);
        });
    }

    private String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
