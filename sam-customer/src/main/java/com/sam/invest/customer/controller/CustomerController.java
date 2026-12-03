package com.sam.invest.customer.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.customer.controller.vo.CustomerPageReqVO;
import com.sam.invest.customer.controller.vo.CustomerRespVO;
import com.sam.invest.customer.controller.vo.CustomerSaveReqVO;
import com.sam.invest.customer.controller.vo.CustomerStatusReqVO;
import com.sam.invest.customer.controller.vo.FundAccountAdjustReqVO;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.customer.service.CustomerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "客户管理")
@RestController
@RequestMapping("/customer")
@RequiredArgsConstructor
public class CustomerController {

    private final CustomerService customerService;
    private final CustomerFundAccountService fundAccountService;

    @Operation(summary = "客户分页")
    @SaCheckPermission("customer:query")
    @GetMapping("/page")
    public CommonResult<PageResult<CustomerRespVO>> getCustomerPage(@Valid CustomerPageReqVO pageReqVO) {
        return CommonResult.success(customerService.getCustomerPage(pageReqVO));
    }

    @Operation(summary = "客户详情（含资金账户）")
    @SaCheckPermission("customer:query")
    @GetMapping("/detail")
    public CommonResult<CustomerRespVO> getCustomerDetail(@RequestParam("id") Long id) {
        return CommonResult.success(customerService.getCustomerDetail(id));
    }

    @Operation(summary = "客户列表（按 ID，供交易下单选择）")
    @SaCheckPermission("customer:query")
    @GetMapping("/list-by-ids")
    public CommonResult<List<CustomerRespVO>> getCustomerListByIds(@RequestParam("ids") List<Long> ids) {
        return CommonResult.success(customerService.getCustomerListByIds(ids).stream()
                .map(c -> {
                    CustomerRespVO vo = new CustomerRespVO();
                    vo.setId(c.getId());
                    vo.setCustomerNo(c.getCustomerNo());
                    vo.setName(c.getName());
                    vo.setType(c.getType());
                    vo.setRiskLevel(c.getRiskLevel());
                    vo.setStatus(c.getStatus());
                    return vo;
                }).toList());
    }

    @Operation(summary = "新建客户")
    @SaCheckPermission("customer:save")
    @OperLog(module = "客户管理", operation = "新建客户")
    @PostMapping("/create")
    public CommonResult<Long> createCustomer(@Valid @RequestBody CustomerSaveReqVO reqVO) {
        return CommonResult.success(customerService.createCustomer(reqVO));
    }

    @Operation(summary = "更新客户")
    @SaCheckPermission("customer:save")
    @OperLog(module = "客户管理", operation = "更新客户")
    @PutMapping("/update")
    public CommonResult<Void> updateCustomer(@Valid @RequestBody CustomerSaveReqVO reqVO) {
        customerService.updateCustomer(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "冻结 / 解冻")
    @SaCheckPermission("customer:save")
    @OperLog(module = "客户管理", operation = "冻结/解冻客户")
    @PutMapping("/status")
    public CommonResult<Void> updateStatus(@Valid @RequestBody CustomerStatusReqVO reqVO) {
        customerService.updateStatus(reqVO.getId(), reqVO.getStatus());
        return CommonResult.success();
    }

    @Operation(summary = "资金账户充值入账")
    @SaCheckPermission("customer:save")
    @OperLog(module = "客户管理", operation = "资金账户充值")
    @PostMapping("/fund-account/recharge")
    public CommonResult<Void> recharge(@Valid @RequestBody FundAccountAdjustReqVO reqVO) {
        fundAccountService.recharge(reqVO.getAccountId(), reqVO.getAmount(), reqVO.getRemark());
        return CommonResult.success();
    }

    @Operation(summary = "资金账户提现出金")
    @SaCheckPermission("customer:save")
    @OperLog(module = "客户管理", operation = "资金账户提现")
    @PostMapping("/fund-account/withdraw")
    public CommonResult<Void> withdraw(@Valid @RequestBody FundAccountAdjustReqVO reqVO) {
        fundAccountService.withdraw(reqVO.getAccountId(), reqVO.getAmount(), reqVO.getRemark());
        return CommonResult.success();
    }

    @Operation(summary = "客户资金流水明细分页")
    @SaCheckPermission("customer:query")
    @GetMapping("/fund-txn/page")
    public CommonResult<PageResult<CustomerFundTxnDO>> getFundTxnPage(
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "accountId", required = false) Long accountId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(fundAccountService.getFundTxnPage(customerId, accountId, pageNo, pageSize));
    }
}
