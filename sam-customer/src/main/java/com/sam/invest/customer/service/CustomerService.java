package com.sam.invest.customer.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.customer.controller.vo.CustomerPageReqVO;
import com.sam.invest.customer.controller.vo.CustomerRespVO;
import com.sam.invest.customer.controller.vo.CustomerSaveReqVO;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;

import java.util.List;

/**
 * 客户服务。
 */
public interface CustomerService {

    PageResult<CustomerRespVO> getCustomerPage(CustomerPageReqVO pageReqVO);

    /** 客户详情（含资金账户） */
    CustomerRespVO getCustomerDetail(Long id);

    /** 供其他模块按 ID 批量取客户（内部全量查，如分红计税判定） */
    List<CustomerDO> getCustomerListByIds(List<Long> ids);

    /** 供前端按 ID 批量取客户（强制数据权限过滤） */
    List<CustomerDO> getScopedCustomerListByIds(List<Long> ids);

    CustomerDO getValidCustomer(Long id);

    Long createCustomer(CustomerSaveReqVO reqVO);

    void updateCustomer(CustomerSaveReqVO reqVO);

    void updateStatus(Long id, Integer status);

    /** 变更客户银行收付款账户（受双人复核 BANK_ACCOUNT_CHANGE 策略保护） */
    void updateCustomerBankAccount(Long customerId, Long fundAccountId,
                                   String bankName, String bankNo,
                                   String bankAccountNo, String bankAccountName);

    /** 按中登 TA 账户状态筛选客户（供 OFD A1 账户申请导出使用） */
    List<CustomerDO> listCustomersForOfdAccount(String taAccountStatus);

    /** 按客户编号（TransactionAccountID）查询客户 */
    CustomerDO getByCustomerNo(String customerNo);

    /** 原子更新客户中登基金账号与 TA 账户状态 */
    void updateTaAccountState(Long customerId, String taAccountNo, String taAccountStatus, String operator);
}
