package com.sam.invest.dashboard.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.BankTransactionMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 工作台与导出中心共享的数据范围过滤工具。
 */
final class DashboardScopeFilter {

    private DashboardScopeFilter() {
    }

    static boolean isOrgAndBookAllowed(DataScopeInfo scope, String orgCode, String bookCode) {
        if (!scope.isAllOrg() && !Objects.equals(scope.getOrgCode(), DataScopeServiceImpl.normalizeOrg(orgCode))) {
            return false;
        }
        return scope.isBookAllowed(bookCode);
    }

    static Map<String, ProductDO> loadProductByAccountMap(ProductMapper productMapper) {
        Map<String, ProductDO> map = new HashMap<>();
        for (ProductDO p : productMapper.selectList(null)) {
            if (p == null) {
                continue;
            }
            if (StringUtils.hasText(p.getRaiseBankAccountNo())) {
                map.putIfAbsent(p.getRaiseBankAccountNo().trim(), p);
            }
            if (StringUtils.hasText(p.getProductBankAccountNo())) {
                map.putIfAbsent(p.getProductBankAccountNo().trim(), p);
            }
        }
        return map;
    }

    static List<BankStatementReconcileDO> filterReconcileRows(List<BankStatementReconcileDO> rows,
                                                              DataScopeInfo scope,
                                                              SettlementBillMapper billMapper,
                                                              BankTransactionMapper bankTransactionMapper,
                                                              ProductMapper productMapper) {
        if (rows.isEmpty() || (scope.isAllOrg() && !scope.isBookRestricted())) {
            return rows;
        }
        Set<Long> billIds = rows.stream()
                .map(BankStatementReconcileDO::getBillId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, SettlementBillDO> billMap = billIds.isEmpty()
                ? Collections.emptyMap()
                : billMapper.selectList(new LambdaQueryWrapper<SettlementBillDO>().in(SettlementBillDO::getId, billIds))
                        .stream().collect(Collectors.toMap(SettlementBillDO::getId, b -> b, (a, b) -> a));

        Set<Long> txnIds = rows.stream()
                .map(BankStatementReconcileDO::getBankTxnId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, BankTransactionDO> txnMap = txnIds.isEmpty()
                ? Collections.emptyMap()
                : bankTransactionMapper.selectList(
                        new LambdaQueryWrapper<BankTransactionDO>().in(BankTransactionDO::getId, txnIds))
                        .stream().collect(Collectors.toMap(BankTransactionDO::getId, t -> t, (a, b) -> a));

        List<ProductDO> allProducts = productMapper.selectList(null);
        Map<Long, ProductDO> prodById = new HashMap<>();
        Map<String, ProductDO> prodByAcc = new HashMap<>();
        for (ProductDO p : allProducts) {
            if (p == null) {
                continue;
            }
            if (p.getId() != null) {
                prodById.put(p.getId(), p);
            }
            if (StringUtils.hasText(p.getRaiseBankAccountNo())) {
                prodByAcc.putIfAbsent(p.getRaiseBankAccountNo().trim(), p);
            }
            if (StringUtils.hasText(p.getProductBankAccountNo())) {
                prodByAcc.putIfAbsent(p.getProductBankAccountNo().trim(), p);
            }
        }

        return rows.stream().filter(r -> {
            if (r.getBillId() != null) {
                SettlementBillDO bill = billMap.get(r.getBillId());
                if (bill != null) {
                    return isOrgAndBookAllowed(scope, bill.getOrgCode(), bill.getBookCode());
                }
            }
            if (r.getBankTxnId() != null) {
                BankTransactionDO txn = txnMap.get(r.getBankTxnId());
                if (txn != null) {
                    if (!scope.isBookAllowed(txn.getBookCode())) {
                        return false;
                    }
                    if (!scope.isAllOrg() && txn.getProductId() != null) {
                        ProductDO tp = prodById.get(txn.getProductId());
                        if (tp != null && !Objects.equals(scope.getOrgCode(),
                                DataScopeServiceImpl.normalizeOrg(tp.getOrgCode()))) {
                            return false;
                        }
                    }
                    return true;
                }
            }
            if (StringUtils.hasText(r.getOurAccountNo())) {
                ProductDO p = prodByAcc.get(r.getOurAccountNo().trim());
                if (p != null) {
                    return isOrgAndBookAllowed(scope, p.getOrgCode(), p.getBookCode());
                }
            }
            return false;
        }).collect(Collectors.toList());
    }
}
