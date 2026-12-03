package com.sam.invest.system.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.operlog.vo.OperLogPageReqVO;
import com.sam.invest.system.dal.dataobject.SysOperLogDO;

public interface SysOperLogService {

    PageResult<SysOperLogDO> getOperLogPage(OperLogPageReqVO pageReqVO);
}
