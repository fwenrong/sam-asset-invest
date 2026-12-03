package com.sam.invest.system.controller.bank;

import cn.dev33.satoken.annotation.SaCheckRole;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.system.controller.bank.vo.BankBranchVO;
import com.sam.invest.system.controller.bank.vo.BankHeadVO;
import com.sam.invest.system.controller.bank.vo.BankImportReqVO;
import com.sam.invest.system.service.BankBranchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 银行联行号：开户行模糊下拉数据源。
 * 查询仅需登录态（基础参考数据，业务表单全员可用）；
 * 同步/导入为管理员操作（联行号文件可达 15 万行，属重操作）。
 */
@Tag(name = "银行联行号")
@RestController
@RequestMapping("/system/bank")
@RequiredArgsConstructor
public class BankBranchController {

    private final BankBranchService bankBranchService;

    @Operation(summary = "总行/法人机构模糊查询（开户行一级下拉）")
    @GetMapping("/head-list")
    public CommonResult<List<BankHeadVO>> getHeadList(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return CommonResult.success(bankBranchService.listHeads(keyword, limit));
    }

    @Operation(summary = "分支/网点模糊查询（开户行二级下拉，可跳过只选总行）")
    @GetMapping("/branch-list")
    public CommonResult<List<BankBranchVO>> getBranchList(
            @RequestParam("headBankNo") String headBankNo,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return CommonResult.success(bankBranchService.listBranches(headBankNo, keyword, limit));
    }

    @Operation(summary = "从配置地址增量同步联行号（管理员）")
    @SaCheckRole("super_admin")
    @OperLog(module = "银行联行号", operation = "增量同步联行号")
    @PostMapping("/sync")
    public CommonResult<Map<String, Object>> sync() {
        String result = bankBranchService.syncFromUrl("manual");
        return CommonResult.success(Map.of("result", result));
    }

    @Operation(summary = "手工导入同格式联行号文件文本（管理员；下载源不可达时兜底）")
    @SaCheckRole("super_admin")
    @OperLog(module = "银行联行号", operation = "手工导入联行号", recordParams = false)
    @PostMapping("/import-text")
    public CommonResult<Map<String, Object>> importText(@Valid @RequestBody BankImportReqVO reqVO) {
        String result = bankBranchService.importText(reqVO.getContent(), "import");
        return CommonResult.success(Map.of("result", result));
    }
}
