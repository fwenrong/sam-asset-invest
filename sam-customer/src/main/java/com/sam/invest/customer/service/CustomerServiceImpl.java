package com.sam.invest.customer.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.controller.vo.CustomerPageReqVO;
import com.sam.invest.customer.controller.vo.CustomerRespVO;
import com.sam.invest.customer.controller.vo.CustomerSaveReqVO;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.mysql.CustomerFundAccountMapper;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.customer.enums.ErrorCodeConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

@Service
@RequiredArgsConstructor
public class CustomerServiceImpl implements CustomerService {

    private final CustomerMapper customerMapper;
    private final CustomerFundAccountMapper fundAccountMapper;
    private final SerialService serialService;

    @Override
    public PageResult<CustomerRespVO> getCustomerPage(CustomerPageReqVO pageReqVO) {
        Page<CustomerDO> page = customerMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<CustomerDO>()
                        .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                                .like(CustomerDO::getName, pageReqVO.getKeyword())
                                .or().like(CustomerDO::getCustomerNo, pageReqVO.getKeyword())
                                .or().like(CustomerDO::getCertNo, pageReqVO.getKeyword()))
                        .eq(pageReqVO.getType() != null, CustomerDO::getType, pageReqVO.getType())
                        .eq(pageReqVO.getStatus() != null, CustomerDO::getStatus, pageReqVO.getStatus())
                        .eq(StringUtils.hasText(pageReqVO.getRiskLevel()), CustomerDO::getRiskLevel, pageReqVO.getRiskLevel())
                        .orderByDesc(CustomerDO::getId));
        List<CustomerRespVO> list = page.getRecords().stream().map(this::toRespVO).toList();
        return PageResult.of(page.getTotal(), list);
    }

    @Override
    public CustomerRespVO getCustomerDetail(Long id) {
        CustomerDO customer = getValidCustomer(id);
        CustomerRespVO vo = toRespVO(customer);
        List<CustomerFundAccountDO> accounts = fundAccountMapper.selectListByCustomerId(id);
        vo.setFundAccounts(accounts.stream().map(this::toAccountVO).toList());
        long totalBalance = accounts.stream()
                .mapToLong(a -> a.getBalance() == null ? 0L : a.getBalance())
                .sum();
        long totalFrozen = accounts.stream()
                .mapToLong(a -> a.getFrozenBalance() == null ? 0L : a.getFrozenBalance())
                .sum();
        vo.setTotalBalance(totalBalance);
        vo.setTotalFrozenBalance(totalFrozen);
        vo.setTotalAvailableBalance(totalBalance - totalFrozen);
        return vo;
    }

    @Override
    public List<CustomerDO> getCustomerListByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return customerMapper.selectList(new LambdaQueryWrapper<CustomerDO>().in(CustomerDO::getId, ids));
    }

    @Override
    public CustomerDO getValidCustomer(Long id) {
        CustomerDO customer = customerMapper.selectById(id);
        if (customer == null) {
            throw ErrorCodeConstants.CUSTOMER_NOT_EXISTS.exception();
        }
        return customer;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createCustomer(CustomerSaveReqVO reqVO) {
        if (customerMapper.selectByCertNo(reqVO.getCertType(), reqVO.getCertNo()) != null) {
            throw ErrorCodeConstants.CUSTOMER_CERT_DUPLICATE.exception();
        }
        CustomerDO customer = new CustomerDO();
        copyFromReq(reqVO, customer);
        customer.setCustomerNo(nextCustomerNo());
        customer.setStatus(0);
        if (!StringUtils.hasText(customer.getRiskLevel())) {
            customer.setRiskLevel("R2");
        }
        if (customer.getRiskAssessTime() == null) {
            customer.setRiskAssessTime(LocalDateTime.now());
        }
        if (customer.getRiskExpireDate() == null) {
            customer.setRiskExpireDate(LocalDate.now().plusYears(1));
        }
        if (customer.getProfessionalInvestor() == null) {
            customer.setProfessionalInvestor(0);
        }
        customerMapper.insert(customer);
        saveBankAccount(reqVO, customer.getId());
        return customer.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateCustomer(CustomerSaveReqVO reqVO) {
        CustomerDO customer = getValidCustomer(reqVO.getId());
        CustomerDO sameCert = customerMapper.selectByCertNo(reqVO.getCertType(), reqVO.getCertNo());
        if (sameCert != null && !Objects.equals(sameCert.getId(), customer.getId())) {
            throw ErrorCodeConstants.CUSTOMER_CERT_DUPLICATE.exception();
        }
        copyFromReq(reqVO, customer);
        customerMapper.updateById(customer);
        if (reqVO.getBankAccount() != null && StringUtils.hasText(reqVO.getBankAccount().getBankAccountNo())) {
            saveBankAccount(reqVO, customer.getId());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        getValidCustomer(id);
        String operator = getUsernameOrSystem();
        customerMapper.update(null, new LambdaUpdateWrapper<CustomerDO>()
                .eq(CustomerDO::getId, id)
                .set(CustomerDO::getStatus, status)
                .set(CustomerDO::getUpdater, operator));
        // 冻结客户时同步级联冻结其资金账户，解冻不做级联（由清算岗逐户确认）
        if (status == 1) {
            fundAccountMapper.update(null, new LambdaUpdateWrapper<CustomerFundAccountDO>()
                    .eq(CustomerFundAccountDO::getCustomerId, id)
                    .set(CustomerFundAccountDO::getStatus, 1)
                    .set(CustomerFundAccountDO::getUpdater, operator));
        }
    }

    private void saveBankAccount(CustomerSaveReqVO reqVO, Long customerId) {
        CustomerSaveReqVO.BankAccount bank = reqVO.getBankAccount();
        CustomerFundAccountDO account = new CustomerFundAccountDO();
        account.setCustomerId(customerId);
        account.setBankName(bank.getBankName());
        account.setBankNo(bank.getBankNo());
        account.setBankAccountNo(bank.getBankAccountNo());
        account.setBankAccountName(StringUtils.hasText(bank.getBankAccountName()) ? bank.getBankAccountName() : reqVO.getName());
        account.setAccountNo(nextBizNo("FA"));
        account.setBalance(0L);
        account.setFrozenBalance(0L);
        account.setStatus(0);
        fundAccountMapper.insert(account);
    }

    private void copyFromReq(CustomerSaveReqVO reqVO, CustomerDO customer) {
        String oldRisk = customer.getRiskLevel();
        customer.setName(reqVO.getName());
        customer.setType(reqVO.getType());
        customer.setCertType(reqVO.getCertType());
        customer.setCertNo(reqVO.getCertNo());
        customer.setMobile(reqVO.getMobile());
        customer.setEmail(reqVO.getEmail());
        customer.setRiskLevel(reqVO.getRiskLevel());
        if (reqVO.getRiskExpireDate() != null) {
            customer.setRiskExpireDate(reqVO.getRiskExpireDate());
        }
        if (reqVO.getProfessionalInvestor() != null) {
            customer.setProfessionalInvestor(reqVO.getProfessionalInvestor());
        }
        if (StringUtils.hasText(reqVO.getRiskLevel()) && !Objects.equals(oldRisk, reqVO.getRiskLevel())) {
            customer.setRiskAssessTime(LocalDateTime.now());
            if (reqVO.getRiskExpireDate() == null && customer.getRiskExpireDate() == null) {
                customer.setRiskExpireDate(LocalDate.now().plusYears(1));
            }
        }
        customer.setRemark(reqVO.getRemark() == null ? customer.getRemark() : reqVO.getRemark());
    }

    /** 客户编号：C + yyMMdd + 8 位流水（号段服务原子发号，并发唯一） */
    private String nextCustomerNo() {
        return nextBizNo("C");
    }

    private String nextBizNo(String prefix) {
        String key = serialService.dateKey(prefix);
        return key + serialService.nextFormatted(key, 8);
    }

    private CustomerRespVO toRespVO(CustomerDO customer) {
        CustomerRespVO vo = new CustomerRespVO();
        vo.setId(customer.getId());
        vo.setCustomerNo(customer.getCustomerNo());
        vo.setName(customer.getName());
        vo.setType(customer.getType());
        vo.setCertType(customer.getCertType());
        vo.setCertNo(customer.getCertNo());
        vo.setMobile(customer.getMobile());
        vo.setEmail(customer.getEmail());
        vo.setRiskLevel(customer.getRiskLevel());
        vo.setRiskExpireDate(customer.getRiskExpireDate());
        vo.setRiskAssessTime(customer.getRiskAssessTime());
        vo.setRiskExpired(customer.getRiskExpireDate() != null && customer.getRiskExpireDate().isBefore(LocalDate.now()));
        vo.setProfessionalInvestor(customer.getProfessionalInvestor() == null ? 0 : customer.getProfessionalInvestor());
        vo.setStatus(customer.getStatus());
        vo.setRemark(customer.getRemark());
        vo.setCreateTime(customer.getCreateTime());
        return vo;
    }

    private CustomerRespVO.FundAccount toAccountVO(CustomerFundAccountDO account) {
        CustomerRespVO.FundAccount vo = new CustomerRespVO.FundAccount();
        vo.setId(account.getId());
        vo.setAccountNo(account.getAccountNo());
        vo.setBankName(account.getBankName());
        vo.setBankNo(account.getBankNo());
        vo.setBankAccountNo(account.getBankAccountNo());
        vo.setBankAccountName(account.getBankAccountName());
        long bal = account.getBalance() == null ? 0L : account.getBalance();
        long frz = account.getFrozenBalance() == null ? 0L : account.getFrozenBalance();
        vo.setBalance(bal);
        vo.setFrozenBalance(frz);
        vo.setAvailableBalance(bal - frz);
        vo.setStatus(account.getStatus());
        vo.setVerifyStatus(account.getVerifyStatus() == null ? 0 : account.getVerifyStatus());
        vo.setVerifyMobile(account.getVerifyMobile());
        vo.setVerifyChannel(account.getVerifyChannel());
        vo.setVerifyTime(account.getVerifyTime());
        return vo;
    }
}
