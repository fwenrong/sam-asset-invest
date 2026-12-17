package com.sam.invest.product.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.product.controller.vo.NavSaveReqVO;
import com.sam.invest.product.controller.vo.ProductFeeTierVO;
import com.sam.invest.product.controller.vo.ProductPageReqVO;
import com.sam.invest.product.controller.vo.ProductRespVO;
import com.sam.invest.product.controller.vo.ProductRulesSaveReqVO;
import com.sam.invest.product.controller.vo.ProductSaveReqVO;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;

import java.util.List;

/**
 * 产品服务。
 */
public interface ProductService {

    PageResult<ProductRespVO> getProductPage(ProductPageReqVO pageReqVO);

    /** 产品详情（含净值历史） */
    ProductRespVO getProductDetail(Long id);

    /** 供其他模块按 ID 批量取产品（下单选择等） */
    List<ProductDO> getProductListByIds(List<Long> ids);

    /** 查询全部非清算状态产品（日终计提与批处理使用） */
    List<ProductDO> listActiveProducts();

    /** 按产品代码查询产品（供 OFD 参数导入/对账使用，无数据权限拦截） */
    ProductDO findByProductCode(String productCode);

    /** 查询指定净值日的全部净值记录（供 OFD 05 净值参数导出使用） */
    List<ProductNavDO> listNavsByDate(java.time.LocalDate navDate);

    ProductDO getValidProduct(Long id);

    Long createProduct(ProductSaveReqVO reqVO);

    void updateProduct(ProductSaveReqVO reqVO);

    /** 0-恢复申购 1-暂停申购 2-清算中 */
    void updateStatus(Long id, Integer status);

    /** 录入净值：写 product_nav 并回写 product 最新净值 */
    void addNav(NavSaveReqVO reqVO);

    void addNav(NavSaveReqVO reqVO, String sourceCode);

    /** 查询指定日期（含）及之前的最新净值（缺省回退产品当前最新净值） */
    java.math.BigDecimal getNavOnOrBefore(Long productId, java.time.LocalDate navDate);

    /** 估值用途，缺失时允许回退历史或当前净值。 */
    java.math.BigDecimal getNavForApplyDate(Long productId, java.time.LocalDate applyDate);

    ProductNavDO findOfficialNav(Long productId, java.time.LocalDate navDate);

    /** 查询产品阶梯费率列表 */
    List<ProductFeeTierVO> listFeeTiers(Long productId, Integer bizType);

    /** 保存产品适当性开关、申赎限额/保留份额与阶梯费率规则 */
    void saveRules(ProductRulesSaveReqVO reqVO);

    /** 按单笔申购金额匹配阶梯申购费率 */
    FeeRateMatch resolvePurchaseFeeRate(ProductDO product, Long amountFen);

    /** 按持有自然日天数匹配赎回费率（含短期惩罚性费率） */
    FeeRateMatch resolveRedeemFeeRate(ProductDO product, long holdingDays);

    /** 原子扣减货币基金 T+0 垫资池额度（无总额度限制时跳过） */
    void consumeQuickRedeemPool(Long productId, Long amountFen);

    /** 回补货币基金 T+0 垫资池额度 */
    void replenishQuickRedeemPool(Long productId, Long amountFen);

    /** 募集期基金成立：将募集中状态推进为正常开放（若设置了未来封闭期则进入封闭期） */
    void markEstablished(Long productId, java.time.LocalDate establishDate);

    /** 查询所有处于募集中状态（status=3）的产品（供日终募集期结束检查使用） */
    List<ProductDO> listRaisingProducts();

    /** 标记募集失败：仅募集中（status=3）可推进至募集失败（status=5） */
    void markRaiseFailed(Long productId, String reason, String operator);

    /** 发起产品清盘冻结：非终态/非募集产品推进至清算中（status=2） */
    void markLiquidating(Long productId, java.time.LocalDate liquidateDate, String reason, String operator);

    /** 完成产品清盘归档：清算中（status=2）推进至已清盘（status=6），规模清零 */
    void markLiquidated(Long productId, java.time.LocalDate liquidateDate, String operator);

    /** 更新货币基金最新万份收益、七日年化与净值日期 */
    void updateMoneyFundYield(Long productId, java.time.LocalDate yieldDate,
                              java.math.BigDecimal profit10k, java.math.BigDecimal annualized7d);

    /** 变更产品募集/专户银行账户（受双人复核 BANK_ACCOUNT_CHANGE 策略保护） */
    void updateProductBankAccounts(Long productId,
                                   String raiseBankName, String raiseBankAccountNo,
                                   String raiseBankAccountName, String raiseBankNo,
                                   String productBankName, String productBankAccountNo,
                                   String productBankAccountName, String productBankNo);

    /** 应用已审批通过的正式净值更正（更新 product_nav 版本及最新净值主表） */
    ProductNavDO applyApprovedNavCorrection(Long productId, java.time.LocalDate navDate,
                                            java.math.BigDecimal newNav, java.math.BigDecimal newNavAcc,
                                            String reason, String operator);
}
