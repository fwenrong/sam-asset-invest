package com.sam.invest.system.controller.operlog;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.operlog.vo.OperLogPageReqVO;
import com.sam.invest.system.dal.dataobject.SysOperLogDO;
import com.sam.invest.system.service.SysOperLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "操作审计日志")
@RestController
@RequestMapping("/system/oper-log")
@RequiredArgsConstructor
public class SysOperLogController {

    private final SysOperLogService operLogService;

    @Operation(summary = "操作日志分页")
    @SaCheckPermission("system:oper-log:query")
    @GetMapping("/page")
    public CommonResult<PageResult<SysOperLogDO>> getOperLogPage(@Valid OperLogPageReqVO pageReqVO) {
        return CommonResult.success(operLogService.getOperLogPage(pageReqVO));
    }
}
