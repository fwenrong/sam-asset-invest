package com.sam.invest.system.controller.book;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import com.sam.invest.system.service.FinLedgerBookService;
import com.sam.invest.system.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "多法人财务账套")
@RestController
@RequestMapping("/system/books")
@RequiredArgsConstructor
public class FinLedgerBookController {

    private final FinLedgerBookService finLedgerBookService;

    @Operation(summary = "查询当前用户权限内的独立法人财务账套列表")
    @SaCheckPermission("system:book:query")
    @GetMapping
    public CommonResult<List<FinLedgerBookDO>> list() {
        return CommonResult.success(finLedgerBookService.listBooks());
    }

    @Operation(summary = "查询当前用户所属主财务账套")
    @GetMapping("/current")
    public CommonResult<FinLedgerBookDO> current() {
        return CommonResult.success(finLedgerBookService.getCurrentUserBook());
    }

    @Operation(summary = "查询指定财务账套详情（受机构/账套隔离守卫保护）")
    @SaCheckPermission("system:book:query")
    @GetMapping("/detail")
    public CommonResult<FinLedgerBookDO> detail(@RequestParam("bookCode") String bookCode) {
        return CommonResult.success(finLedgerBookService.getByBookCode(bookCode));
    }

    @Operation(summary = "新增独立法人财务账套与反洗钱阈值配置")
    @SaCheckPermission("system:book:manage")
    @OperLog(module = "多法人账套", operation = "新增财务账套")
    @PostMapping
    public CommonResult<FinLedgerBookDO> create(@RequestBody FinLedgerBookDO req) {
        return CommonResult.success(finLedgerBookService.saveBook(req, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "更新法人财务账套参数与反洗钱阈值")
    @SaCheckPermission("system:book:manage")
    @OperLog(module = "多法人账套", operation = "修改财务账套")
    @PutMapping
    public CommonResult<FinLedgerBookDO> update(@RequestBody FinLedgerBookDO req) {
        return CommonResult.success(finLedgerBookService.saveBook(req, SecurityUtils.getUsernameOrSystem()));
    }
}
