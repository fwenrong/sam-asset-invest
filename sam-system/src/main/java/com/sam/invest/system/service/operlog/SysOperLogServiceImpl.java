package com.sam.invest.system.service.operlog;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.operlog.vo.OperLogPageReqVO;
import com.sam.invest.system.dal.dataobject.SysOperLogDO;
import com.sam.invest.system.dal.mysql.SysOperLogMapper;
import com.sam.invest.system.service.SysOperLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class SysOperLogServiceImpl implements SysOperLogService {

    private final SysOperLogMapper operLogMapper;

    @Override
    public PageResult<SysOperLogDO> getOperLogPage(OperLogPageReqVO pageReqVO) {
        Page<SysOperLogDO> page = operLogMapper.selectPage(
                new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<SysOperLogDO>()
                        .eq(StringUtils.hasText(pageReqVO.getModule()), SysOperLogDO::getModule, pageReqVO.getModule())
                        .like(StringUtils.hasText(pageReqVO.getUsername()), SysOperLogDO::getUsername, pageReqVO.getUsername())
                        .eq(pageReqVO.getResultCode() != null, SysOperLogDO::getResultCode, pageReqVO.getResultCode())
                        .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                                .like(SysOperLogDO::getOperation, pageReqVO.getKeyword())
                                .or().like(SysOperLogDO::getMethod, pageReqVO.getKeyword())
                                .or().like(SysOperLogDO::getParams, pageReqVO.getKeyword()))
                        .orderByDesc(SysOperLogDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }
}
