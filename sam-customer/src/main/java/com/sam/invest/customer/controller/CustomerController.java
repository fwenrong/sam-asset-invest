package com.sam.invest.customer.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.customer.controller.vo.CustomerPageReqVO;
import com.sam.invest.customer.controller.vo.CustomerRespVO;
import com.sam.invest.customer.controller.vo.CustomerSaveReqVO;
import com.sam.invest.customer.controller.vo.CustomerStatusReqVO;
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
    @PostMapping("/create")
    public CommonResult<Long> createCustomer(@Valid @RequestBody CustomerSaveReqVO reqVO) {
        return CommonResult.success(customerService.createCustomer(reqVO));
    }

    @Operation(summary = "更新客户")
    @SaCheckPermission("customer:save")
    @PutMapping("/update")
    public CommonResult<Void> updateCustomer(@Valid @RequestBody CustomerSaveReqVO reqVO) {
        customerService.updateCustomer(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "冻结 / 解冻")
    @SaCheckPermission("customer:save")
    @PutMapping("/status")
    public CommonResult<Void> updateStatus(@Valid @RequestBody CustomerStatusReqVO reqVO) {
        customerService.updateStatus(reqVO.getId(), reqVO.getStatus());
        return CommonResult.success();
    }
}
