package com.sam.invest.ta.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.holding.controller.vo.HoldingRespVO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.controller.vo.NavSaveReqVO;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.gateway.GatewayCryptoUtil;
import com.sam.invest.ta.dal.dataobject.OfdExchangeLogDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.OfdExchangeLogMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.ta.service.manager.OfdExchangeManager;
import com.sam.invest.ta.service.ofd.OfdFixedCodec;
import com.sam.invest.ta.service.port.OfdDividendParamPort;
import com.sam.invest.trade.controller.vo.OrderCancelReqVO;
import com.sam.invest.trade.controller.vo.OrderPageReqVO;
import com.sam.invest.trade.controller.vo.OrderRespVO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 中登 OFD 报盘文件（A1/A2 账户、01/02 交易、03 分红登记、04 持仓对账、05 净值、06 分红参数、OFDINDEX 索引）
 * 编解码、导出与导入核对实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OfdExchangeServiceImpl implements OfdExchangeService {

    private static final String DEFAULT_SENDER = "SAM001";
    private static final String DEFAULT_RECEIVER = "CSDSC";

    private final TradeOrderService tradeOrderService;
    private final TaService taService;
    private final HoldingService holdingService;
    private final ProductService productService;
    private final CustomerService customerService;
    private final ObjectProvider<OfdDividendParamPort> dividendParamPortProvider;
    private final ExternalTaProperties externalTaProperties;
    private final TaConfirmMapper confirmMapper;
    private final OfdExchangeLogMapper ofdLogMapper;
    private final OfdExchangeManager ofdExchangeManager;
    private final SerialService serialService;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public Map<String, Object> exportApplyOfd(LocalDate tradeDate, String operator) {
        return exportApplyOfd(tradeDate, OfdFixedCodec.FORMAT_PIPE, operator);
    }

    @Override
    public Map<String, Object> exportApplyOfd(LocalDate tradeDate, String format, String operator) {
        LocalDate targetDate = tradeDate != null ? tradeDate : LocalDate.now();
        String fmt = OfdFixedCodec.normalizeFormat(format);
        OrderPageReqVO req = new OrderPageReqVO();
        req.setPageNo(1);
        req.setPageSize(200);
        if (tradeDate != null) {
            req.setBeginDate(targetDate.toString());
            req.setEndDate(targetDate.toString());
        }
        List<OrderRespVO> candidates = tradeOrderService.getOrderPage(req).getList().stream()
                .filter(o -> OrderStatusEnum.SUBMIT.name().equals(o.getStatus())
                        || OrderStatusEnum.PAID.name().equals(o.getStatus()))
                .toList();

        String compact = targetDate.format(OfdFixedCodec.COMPACT_DATE);
        List<Map<String, String>> rows = new ArrayList<>(candidates.size());
        for (OrderRespVO o : candidates) {
            String bizCode = Integer.valueOf(0).equals(o.getBizType())
                    ? (Integer.valueOf(1).equals(o.getOrderKind()) ? "120" : "122")
                    : "124";
            Map<String, String> row = new LinkedHashMap<>();
            row.put("AppSheetSerialNo", safe(o.getOrderNo()));
            row.put("BusinessCode", bizCode);
            row.put("FundCode", safe(o.getProductCode()));
            row.put("TransactionAccountID", String.valueOf(o.getCustomerId()));
            row.put("ApplicationVol", o.getShares() != null ? o.getShares().toPlainString() : "0");
            row.put("ApplicationAmount", String.valueOf(o.getAmount() != null ? o.getAmount() : 0L));
            row.put("ApplyDate", OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                    ? toCompactDateStr(o.getApplyDate(), targetDate)
                    : String.valueOf(o.getApplyDate()));
            row.put("Status", safe(o.getStatus()));
            rows.add(row);
        }

        String content = OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                ? OfdFixedCodec.encodeFixedFile(DEFAULT_SENDER, DEFAULT_RECEIVER, targetDate, "001", "01",
                OfdFixedCodec.SPEC_01, rows)
                : OfdFixedCodec.encodePipeFile(DEFAULT_SENDER, DEFAULT_RECEIVER, targetDate, "001", "01",
                OfdFixedCodec.SPEC_01, rows);

        String fileName = "OFD_" + DEFAULT_SENDER + "_" + DEFAULT_RECEIVER + "_" + compact + "_01.txt";
        return finalizeExport("01", fmt, "MANUAL", fileName, targetDate, rows.size(), content, operator,
                "导出 01 申赎申请报盘(" + fmt + ")");
    }

    @Override
    public Map<String, Object> exportConfirmOfd(LocalDate confirmDate, String operator) {
        return exportConfirmOfd(confirmDate, OfdFixedCodec.FORMAT_PIPE, operator);
    }

    @Override
    public Map<String, Object> exportConfirmOfd(LocalDate confirmDate, String format, String operator) {
        LocalDate targetDate = confirmDate != null ? confirmDate : LocalDate.now();
        String fmt = OfdFixedCodec.normalizeFormat(format);
        List<TaConfirmDO> confirms = confirmMapper.selectByConfirmDate(targetDate);
        String compact = targetDate.format(OfdFixedCodec.COMPACT_DATE);

        List<Map<String, String>> rows = new ArrayList<>(confirms.size());
        for (TaConfirmDO c : confirms) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("AppSheetSerialNo", c.getOrderNo() != null ? c.getOrderNo() : c.getConfirmNo());
            row.put("TASerialNo", safe(c.getConfirmNo()));
            row.put("FundCode", safe(c.getProductCode()));
            row.put("TransactionAccountID", String.valueOf(c.getCustomerId()));
            row.put("ConfirmedVol", c.getConfirmShares().toPlainString());
            row.put("ConfirmedAmount", String.valueOf(c.getConfirmAmount()));
            row.put("NAV", c.getNav().toPlainString());
            row.put("Fee", String.valueOf(c.getFee() != null ? c.getFee() : 0L));
            row.put("ReturnCode", "0000");
            row.put("ConfirmDate", OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                    ? toCompactDateStr(c.getConfirmDate(), targetDate)
                    : String.valueOf(c.getConfirmDate()));
            rows.add(row);
        }

        String content = OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                ? OfdFixedCodec.encodeFixedFile(DEFAULT_RECEIVER, DEFAULT_SENDER, targetDate, "001", "02",
                OfdFixedCodec.SPEC_02, rows)
                : OfdFixedCodec.encodePipeFile(DEFAULT_RECEIVER, DEFAULT_SENDER, targetDate, "001", "02",
                OfdFixedCodec.SPEC_02, rows);

        String fileName = "OFD_" + DEFAULT_RECEIVER + "_" + DEFAULT_SENDER + "_" + compact + "_02.txt";
        return finalizeExport("02", fmt, "MANUAL", fileName, targetDate, rows.size(), content, operator,
                "导出 02 份额确认回盘(" + fmt + ")");
    }

    @Override
    public Map<String, Object> importConfirmOfd(String fileName, String content, String operator) {
        return importConfirmOfd(fileName, content, "MANUAL", operator);
    }

    @Override
    public Map<String, Object> importConfirmOfd(String fileName, String content, String channelMode, String operator) {
        OfdFixedCodec.ParsedOfd parsed = OfdFixedCodec.parseOfdText(content, "02");
        List<ConfirmRow> items = extractConfirmRows(parsed);
        if (items.isEmpty()) {
            throw new ServiceException(400, "OFD 回盘文件未解析到有效确认明细行");
        }

        int successCount = 0;
        int failedCount = 0;
        List<String> errors = new ArrayList<>();

        for (ConfirmRow item : items) {
            if (item.formatError() != null) {
                failedCount++;
                errors.add(item.formatError());
                continue;
            }
            try {
                TradeOrderDO order = tradeOrderService.getByOrderNo(item.orderNo());
                if (order == null) {
                    failedCount++;
                    errors.add("未找到系统订单号: " + item.orderNo());
                    continue;
                }
                if (!"0000".equals(item.returnCode()) && !"0".equals(item.returnCode())) {
                    if (OrderStatusEnum.SUBMIT.name().equals(order.getStatus())) {
                        OrderCancelReqVO c = new OrderCancelReqVO();
                        c.setId(order.getId());
                        c.setReason("外接TA OFD回盘确认失败(" + item.returnCode() + ")");
                        tradeOrderService.cancelOrder(c);
                    }
                    failedCount++;
                    errors.add("订单 " + item.orderNo() + " 外接TA返回失败码 " + item.returnCode());
                    continue;
                }
                if (StringUtils.hasText(item.fundCode()) && !item.fundCode().equals(order.getProductCode())) {
                    throw new ServiceException(400, "OFD 回盘产品代码与订单不一致");
                }
                TaService.OfdConfirmation report = new TaService.OfdConfirmation(
                        item.nav(), item.shares(), item.amountFen(), item.feeFen());
                taService.confirmFromOfd(order.getId(), report, operator);
                successCount++;
            } catch (Exception ex) {
                failedCount++;
                errors.add("订单 " + item.orderNo() + " 导入处理异常: " + ex.getMessage());
            }
        }

        String status = failedCount == 0 ? "SUCCESS" : (successCount > 0 ? "PARTIAL" : "FAILED");
        String useName = StringUtils.hasText(fileName) ? fileName : "OFD_IMPORT_" + System.currentTimeMillis() + ".txt";
        String batchNo = nextBatchNo();
        String preview = errors.isEmpty() ? "全部确认明细匹配并登记一致" : String.join("；", errors);
        String checksum = OfdFixedCodec.sha256Hex(OfdFixedCodec.encodeContentBytes(content, parsed.formatType()));
        saveLog(batchNo, "02", "IMPORT", parsed.formatType(), normalizeChannel(channelMode), useName,
                parsed.bizDate(), items.size(), successCount, failedCount, status, checksum, preview,
                operator, "导入 02 确认回盘(" + parsed.formatType() + ")");

        Map<String, Object> res = new HashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileName", useName);
        res.put("formatType", parsed.formatType());
        res.put("recordCount", items.size());
        res.put("successCount", successCount);
        res.put("failedCount", failedCount);
        res.put("status", status);
        res.put("errors", errors);
        return res;
    }

    @Override
    public Map<String, Object> exportDividendOfd(LocalDate dividendDate, Long productId, String operator) {
        return exportDividendOfd(dividendDate, productId, OfdFixedCodec.FORMAT_PIPE, operator);
    }

    @Override
    public Map<String, Object> exportDividendOfd(LocalDate dividendDate, Long productId, String format, String operator) {
        LocalDate targetDate = dividendDate != null ? dividendDate : LocalDate.now();
        String fmt = OfdFixedCodec.normalizeFormat(format);
        List<TaConfirmDO> reinvests = confirmMapper.selectByConfirmDate(targetDate).stream()
                .filter(c -> Integer.valueOf(2).equals(c.getBizType())
                        && Integer.valueOf(0).equals(c.getStatus())
                        && (productId == null || productId.equals(c.getProductId())))
                .toList();
        String compact = targetDate.format(OfdFixedCodec.COMPACT_DATE);

        List<Map<String, String>> rows = new ArrayList<>(reinvests.size());
        for (TaConfirmDO c : reinvests) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("TASerialNo", safe(c.getConfirmNo()));
            row.put("FundCode", safe(c.getProductCode()));
            row.put("TransactionAccountID", String.valueOf(c.getCustomerId()));
            row.put("DividendType", "1");
            row.put("ReinvestVol", c.getConfirmShares().toPlainString());
            row.put("DividendAmountFen", String.valueOf(c.getConfirmAmount()));
            row.put("NAV", c.getNav().toPlainString());
            row.put("ConfirmDate", OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                    ? toCompactDateStr(c.getConfirmDate(), targetDate)
                    : String.valueOf(c.getConfirmDate()));
            rows.add(row);
        }

        String content = OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                ? OfdFixedCodec.encodeFixedFile(DEFAULT_RECEIVER, DEFAULT_SENDER, targetDate, "001", "03",
                OfdFixedCodec.SPEC_03, rows)
                : OfdFixedCodec.encodePipeFile(DEFAULT_RECEIVER, DEFAULT_SENDER, targetDate, "001", "03",
                OfdFixedCodec.SPEC_03, rows);

        String fileName = "OFD_" + DEFAULT_RECEIVER + "_" + DEFAULT_SENDER + "_" + compact + "_03.txt";
        return finalizeExport("03", fmt, "MANUAL", fileName, targetDate, rows.size(), content, operator,
                "导出 03 分红登记报盘(" + fmt + ")");
    }

    @Override
    public Map<String, Object> reconcileHoldingOfd(String fileName, String content, String operator) {
        return reconcileHoldingOfd(fileName, content, "MANUAL", operator);
    }

    @Override
    public Map<String, Object> reconcileHoldingOfd(String fileName, String content, String channelMode, String operator) {
        OfdFixedCodec.ParsedOfd parsed = OfdFixedCodec.parseOfdText(content, "04");
        List<HoldingCheckRow> items = extractHoldingRows(parsed);
        if (items.isEmpty()) {
            throw new ServiceException(400, "OFD 04 文件未解析到有效持仓行");
        }

        Map<String, ProductDO> productByCode = productService.listActiveProducts().stream()
                .collect(Collectors.toMap(ProductDO::getProductCode, p -> p, (a, b) -> a));
        Map<String, BigDecimal> sysShareByKey = new HashMap<>();

        int matched = 0;
        int mismatch = 0;
        List<Map<String, Object>> discrepancies = new ArrayList<>();

        for (HoldingCheckRow item : items) {
            if (item.errorType() != null) {
                mismatch++;
                discrepancies.add(Map.of("type", item.errorType(), "line", item.rawLine()));
                continue;
            }
            Long customerId = resolveCustomerId(item.accountId());
            if (customerId == null) {
                mismatch++;
                discrepancies.add(Map.of("type", "UNKNOWN_ACCOUNT", "accountId", item.accountId()));
                continue;
            }
            String productCode = item.productCode();
            ProductDO prod = productByCode.get(productCode);
            if (prod != null && !sysShareByKey.containsKey("LOADED:" + prod.getId())) {
                List<HoldingRespVO> pHoldings = holdingService.getHoldingsByProduct(prod.getId());
                for (HoldingRespVO h : pHoldings) {
                    sysShareByKey.put(h.getCustomerId() + "#" + productCode,
                            h.getShares() != null ? h.getShares() : BigDecimal.ZERO);
                }
                sysShareByKey.put("LOADED:" + prod.getId(), BigDecimal.ONE);
            }
            BigDecimal sysShares = sysShareByKey.getOrDefault(customerId + "#" + productCode, BigDecimal.ZERO);
            if (sysShares.compareTo(item.extShares()) == 0) {
                matched++;
            } else {
                mismatch++;
                Map<String, Object> diff = new LinkedHashMap<>();
                diff.put("customerId", customerId);
                diff.put("productCode", productCode);
                diff.put("extShares", item.extShares());
                diff.put("sysShares", sysShares);
                diff.put("diffShares", sysShares.subtract(item.extShares()));
                discrepancies.add(diff);
            }
        }

        String status = mismatch == 0 ? "SUCCESS" : (matched > 0 ? "PARTIAL" : "FAILED");
        String useName = StringUtils.hasText(fileName) ? fileName : "OFD_HOLDING_04_" + System.currentTimeMillis() + ".txt";
        String batchNo = nextBatchNo();
        String preview = "OFD 04 持仓对账完成：一致=" + matched + "，差异=" + mismatch;
        String checksum = OfdFixedCodec.sha256Hex(OfdFixedCodec.encodeContentBytes(content, parsed.formatType()));
        saveLog(batchNo, "04", "IMPORT", parsed.formatType(), normalizeChannel(channelMode), useName,
                parsed.bizDate(), items.size(), matched, mismatch, status, checksum, preview,
                operator, "导入 04 外接TA持仓核对(" + parsed.formatType() + ")");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileName", useName);
        res.put("formatType", parsed.formatType());
        res.put("recordCount", items.size());
        res.put("matchedCount", matched);
        res.put("mismatchCount", mismatch);
        res.put("status", status);
        res.put("discrepancies", discrepancies);
        return res;
    }

    // ==================== 账户类报文 A1 / A2（基金/交易账户开户、销户、变更） ====================

    @Override
    public Map<String, Object> exportAccountOfd(String actionType, LocalDate bizDate, String format, String operator) {
        LocalDate targetDate = bizDate != null ? bizDate : LocalDate.now();
        String fmt = OfdFixedCodec.normalizeFormat(format);
        String action = StringUtils.hasText(actionType) ? actionType.trim().toUpperCase() : "OPEN";
        String compact = targetDate.format(OfdFixedCodec.COMPACT_DATE);

        List<CustomerDO> all = customerService.listCustomersForOfdAccount(null);
        List<CustomerDO> targets = new ArrayList<>();
        for (CustomerDO c : all) {
            String taStatus = StringUtils.hasText(c.getTaAccountStatus()) ? c.getTaAccountStatus() : "UNOPENED";
            if ("OPEN".equals(action)) {
                if ("UNOPENED".equals(taStatus) && !Integer.valueOf(1).equals(c.getStatus())) {
                    targets.add(c);
                }
            } else if ("CLOSE".equals(action)) {
                if (Integer.valueOf(1).equals(c.getStatus()) && "OPENED".equals(taStatus)) {
                    targets.add(c);
                }
            } else {
                if (!"CLOSED".equals(taStatus)) {
                    targets.add(c);
                }
            }
        }

        List<Map<String, String>> rows = new ArrayList<>(targets.size());
        for (CustomerDO c : targets) {
            String bizCode = switch (action) {
                case "CLOSE" -> "002";
                case "MODIFY" -> "003";
                default -> "001";
            };
            String sheetNo = "ACC" + compact + safe(c.getCustomerNo());
            Map<String, String> row = new LinkedHashMap<>();
            row.put("AppSheetSerialNo", sheetNo);
            row.put("BusinessCode", bizCode);
            row.put("TransactionAccountID", safe(c.getCustomerNo()));
            row.put("TAAccountID", safe(c.getTaAccountNo()));
            row.put("InvestorName", safe(c.getName()));
            // 中登规范：0-机构 1-个人（SAM customer.type: 0-个人 1-机构）
            row.put("IndividualOrInstitution", Integer.valueOf(1).equals(c.getType()) ? "0" : "1");
            row.put("CertificateType", String.valueOf(c.getCertType() != null ? c.getCertType() : 0));
            row.put("CertificateNo", safe(c.getCertNo()));
            row.put("MobileTelNo", safe(c.getMobile()));
            row.put("ApplyDate", compact);
            rows.add(row);

            if ("OPEN".equals(action)) {
                customerService.updateTaAccountState(c.getId(), null, "OPEN_SENT", operator);
            } else if ("CLOSE".equals(action)) {
                customerService.updateTaAccountState(c.getId(), null, "CLOSE_SENT", operator);
            }
        }

        String content = OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                ? OfdFixedCodec.encodeFixedFile(DEFAULT_SENDER, DEFAULT_RECEIVER, targetDate, "001", "A1",
                OfdFixedCodec.SPEC_A1, rows)
                : OfdFixedCodec.encodePipeFile(DEFAULT_SENDER, DEFAULT_RECEIVER, targetDate, "001", "A1",
                OfdFixedCodec.SPEC_A1, rows);

        String fileName = "OFD_" + DEFAULT_SENDER + "_" + DEFAULT_RECEIVER + "_" + compact + "_A1.txt";
        Map<String, Object> res = finalizeExport("A1", fmt, "MANUAL", fileName, targetDate, rows.size(), content, operator,
                "导出 A1 账户申请报盘(" + action + "/" + fmt + ")");
        res.put("actionType", action);
        return res;
    }

    @Override
    public Map<String, Object> importAccountConfirmOfd(String fileName, String content, String channelMode, String operator) {
        OfdFixedCodec.ParsedOfd parsed = OfdFixedCodec.parseOfdText(content, "A2");
        List<Map<String, String>> rows = normalizePipeRows(parsed, OfdFixedCodec.SPEC_A2);
        if (rows.isEmpty()) {
            throw new ServiceException(400, "OFD A2 账户确认回盘未解析到有效记录");
        }

        int successCount = 0;
        int failedCount = 0;
        List<String> errors = new ArrayList<>();

        for (Map<String, String> row : rows) {
            String txAcctId = row.getOrDefault("TransactionAccountID", "").trim();
            String taAccountId = row.getOrDefault("TAAccountID", "").trim();
            String bizCode = row.getOrDefault("BusinessCode", "101").trim();
            String returnCode = row.getOrDefault("ReturnCode", "").trim();
            String errDetail = row.getOrDefault("ErrorDetail", "").trim();
            try {
                CustomerDO customer = customerService.getByCustomerNo(txAcctId);
                if (customer == null && txAcctId.matches("^\\d+$")) {
                    customer = customerService.getCustomerListByIds(List.of(Long.parseLong(txAcctId)))
                            .stream().findFirst().orElse(null);
                }
                if (customer == null) {
                    failedCount++;
                    errors.add("未找到客户交易账号: " + txAcctId);
                    continue;
                }
                boolean ok = "0000".equals(returnCode) || "0".equals(returnCode);
                if (!ok) {
                    String revertStatus = "102".equals(bizCode) ? "OPENED" : "UNOPENED";
                    customerService.updateTaAccountState(customer.getId(), null, revertStatus, operator);
                    failedCount++;
                    errors.add("客户 " + customer.getCustomerNo() + " TA账户确认失败(" + returnCode + "): " + errDetail);
                    continue;
                }
                if ("102".equals(bizCode) || "002".equals(bizCode)) {
                    customerService.updateTaAccountState(customer.getId(), null, "CLOSED", operator);
                } else {
                    String assignedTaNo = StringUtils.hasText(taAccountId)
                            ? taAccountId
                            : (StringUtils.hasText(customer.getTaAccountNo()) ? customer.getTaAccountNo()
                            : "TA98" + String.format("%08d", customer.getId()));
                    customerService.updateTaAccountState(customer.getId(), assignedTaNo, "OPENED", operator);
                }
                successCount++;
            } catch (Exception ex) {
                failedCount++;
                errors.add("客户 " + txAcctId + " 账户回盘异常: " + ex.getMessage());
            }
        }

        String status = failedCount == 0 ? "SUCCESS" : (successCount > 0 ? "PARTIAL" : "FAILED");
        String useName = StringUtils.hasText(fileName) ? fileName : "OFD_A2_IMPORT_" + System.currentTimeMillis() + ".txt";
        String batchNo = nextBatchNo();
        String preview = errors.isEmpty() ? "全部账户确认回盘已同步至客户档案" : String.join("；", errors);
        String checksum = OfdFixedCodec.sha256Hex(OfdFixedCodec.encodeContentBytes(content, parsed.formatType()));
        saveLog(batchNo, "A2", "IMPORT", parsed.formatType(), normalizeChannel(channelMode), useName,
                parsed.bizDate(), rows.size(), successCount, failedCount, status, checksum, preview,
                operator, "导入 A2 账户确认回盘(" + parsed.formatType() + ")");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileName", useName);
        res.put("formatType", parsed.formatType());
        res.put("recordCount", rows.size());
        res.put("successCount", successCount);
        res.put("failedCount", failedCount);
        res.put("status", status);
        res.put("errors", errors);
        return res;
    }

    // ==================== 参数类报文 05（净值）/ 06（分红参数） ====================

    @Override
    public Map<String, Object> exportNavParamOfd(LocalDate navDate, String format, String operator) {
        LocalDate targetDate = navDate != null ? navDate : LocalDate.now();
        String fmt = OfdFixedCodec.normalizeFormat(format);
        String compact = targetDate.format(OfdFixedCodec.COMPACT_DATE);

        List<ProductNavDO> navs = productService.listNavsByDate(targetDate);
        List<Long> productIds = navs.stream().map(ProductNavDO::getProductId).distinct().toList();
        Map<Long, ProductDO> productMap = productService.getProductListByIds(productIds).stream()
                .collect(Collectors.toMap(ProductDO::getId, p -> p, (a, b) -> a));

        List<Map<String, String>> rows = new ArrayList<>(navs.size());
        for (ProductNavDO n : navs) {
            ProductDO prod = productMap.get(n.getProductId());
            if (prod == null) {
                continue;
            }
            Map<String, String> row = new LinkedHashMap<>();
            row.put("FundCode", safe(prod.getProductCode()));
            row.put("FundName", StringUtils.hasText(prod.getShortName()) ? prod.getShortName() : safe(prod.getName()));
            row.put("NAV", n.getNav() != null ? n.getNav().toPlainString() : "1.0000");
            row.put("AccumulativeNAV", n.getNavAcc() != null ? n.getNavAcc().toPlainString()
                    : (n.getNav() != null ? n.getNav().toPlainString() : "1.0000"));
            row.put("Profit10k", n.getProfit10k() != null ? n.getProfit10k().toPlainString() : "0");
            row.put("Annualized7d", n.getAnnualized7d() != null ? n.getAnnualized7d().toPlainString() : "0");
            row.put("NavDate", OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt) ? compact : targetDate.toString());
            row.put("FundStatus", String.valueOf(prod.getStatus() != null ? prod.getStatus() : 0));
            rows.add(row);
        }

        String content = OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                ? OfdFixedCodec.encodeFixedFile(DEFAULT_RECEIVER, DEFAULT_SENDER, targetDate, "001", "05",
                OfdFixedCodec.SPEC_05, rows)
                : OfdFixedCodec.encodePipeFile(DEFAULT_RECEIVER, DEFAULT_SENDER, targetDate, "001", "05",
                OfdFixedCodec.SPEC_05, rows);

        String fileName = "OFD_" + DEFAULT_RECEIVER + "_" + DEFAULT_SENDER + "_" + compact + "_05.txt";
        return finalizeExport("05", fmt, "MANUAL", fileName, targetDate, rows.size(), content, operator,
                "导出 05 净值参数报盘(" + fmt + ")");
    }

    @Override
    public Map<String, Object> importNavParamOfd(String fileName, String content, String channelMode, String operator) {
        OfdFixedCodec.ParsedOfd parsed = OfdFixedCodec.parseOfdText(content, "05");
        List<Map<String, String>> rows = normalizePipeRows(parsed, OfdFixedCodec.SPEC_05);
        if (rows.isEmpty()) {
            throw new ServiceException(400, "OFD 05 净值参数报文未解析到有效记录");
        }

        int successCount = 0;
        int failedCount = 0;
        List<String> errors = new ArrayList<>();

        for (Map<String, String> row : rows) {
            String fundCode = row.getOrDefault("FundCode", "").trim();
            try {
                ProductDO prod = productService.findByProductCode(fundCode);
                if (prod == null) {
                    failedCount++;
                    errors.add("未找到产品代码: " + fundCode);
                    continue;
                }
                BigDecimal nav = parseDec(row.get("NAV"));
                if (nav == null || nav.compareTo(BigDecimal.ZERO) <= 0) {
                    failedCount++;
                    errors.add("产品 " + fundCode + " 净值无效: " + row.get("NAV"));
                    continue;
                }
                LocalDate navDate = parseDateFlexible(row.get("NavDate"), parsed.bizDate());
                BigDecimal navAcc = parseDec(row.get("AccumulativeNAV"));
                BigDecimal profit10k = parseDec(row.get("Profit10k"));
                BigDecimal ann7d = parseDec(row.get("Annualized7d"));

                NavSaveReqVO req = new NavSaveReqVO();
                req.setProductId(prod.getId());
                req.setNavDate(navDate);
                req.setNav(nav);
                req.setNavAcc(navAcc != null && navAcc.compareTo(BigDecimal.ZERO) > 0 ? navAcc : nav);
                if (profit10k != null && profit10k.compareTo(BigDecimal.ZERO) > 0) {
                    req.setProfit10k(profit10k);
                }
                if (ann7d != null && ann7d.compareTo(BigDecimal.ZERO) > 0) {
                    req.setAnnualized7d(ann7d);
                }
                productService.addNav(req, "ofd-05");
                successCount++;
            } catch (Exception ex) {
                failedCount++;
                errors.add("产品 " + fundCode + " 净值导入异常: " + ex.getMessage());
            }
        }

        String status = failedCount == 0 ? "SUCCESS" : (successCount > 0 ? "PARTIAL" : "FAILED");
        String useName = StringUtils.hasText(fileName) ? fileName : "OFD_05_IMPORT_" + System.currentTimeMillis() + ".txt";
        String batchNo = nextBatchNo();
        String preview = errors.isEmpty() ? "全部净值参数已作为正式净值(ofd-05)入库" : String.join("；", errors);
        String checksum = OfdFixedCodec.sha256Hex(OfdFixedCodec.encodeContentBytes(content, parsed.formatType()));
        saveLog(batchNo, "05", "IMPORT", parsed.formatType(), normalizeChannel(channelMode), useName,
                parsed.bizDate(), rows.size(), successCount, failedCount, status, checksum, preview,
                operator, "导入 05 净值参数(" + parsed.formatType() + ")");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileName", useName);
        res.put("formatType", parsed.formatType());
        res.put("recordCount", rows.size());
        res.put("successCount", successCount);
        res.put("failedCount", failedCount);
        res.put("status", status);
        res.put("errors", errors);
        return res;
    }

    @Override
    public Map<String, Object> exportDividendParamOfd(LocalDate bizDate, Long productId, String format, String operator) {
        OfdDividendParamPort port = dividendParamPortProvider.getIfAvailable();
        if (port == null) {
            throw new ServiceException(500, "分红参数端口未就绪");
        }
        LocalDate targetDate = bizDate != null ? bizDate : LocalDate.now();
        String fmt = OfdFixedCodec.normalizeFormat(format);
        String compact = targetDate.format(OfdFixedCodec.COMPACT_DATE);

        List<OfdDividendParamPort.DividendParamRecord> params = port.listDividendParams(bizDate, productId);
        List<Map<String, String>> rows = new ArrayList<>(params.size());
        for (OfdDividendParamPort.DividendParamRecord p : params) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("PlanNo", safe(p.planNo()));
            row.put("FundCode", safe(p.productCode()));
            row.put("RecordDate", OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                    ? toCompactDateStr(p.recordDate(), targetDate) : String.valueOf(p.recordDate()));
            row.put("ExDividendDate", OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                    ? toCompactDateStr(p.exNavDate(), targetDate) : String.valueOf(p.exNavDate()));
            row.put("DividendDate", OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                    ? toCompactDateStr(p.payDate(), targetDate) : String.valueOf(p.payDate()));
            row.put("DividendPerUnit", p.dividendPerUnit() != null ? p.dividendPerUnit().toPlainString() : "0");
            row.put("DefDividendMethod", String.valueOf(p.method() != null ? p.method() : 0));
            row.put("PlanStatus", safe(p.status()));
            rows.add(row);
        }

        String content = OfdFixedCodec.FORMAT_FIXED_GBK.equals(fmt)
                ? OfdFixedCodec.encodeFixedFile(DEFAULT_RECEIVER, DEFAULT_SENDER, targetDate, "001", "06",
                OfdFixedCodec.SPEC_06, rows)
                : OfdFixedCodec.encodePipeFile(DEFAULT_RECEIVER, DEFAULT_SENDER, targetDate, "001", "06",
                OfdFixedCodec.SPEC_06, rows);

        String fileName = "OFD_" + DEFAULT_RECEIVER + "_" + DEFAULT_SENDER + "_" + compact + "_06.txt";
        return finalizeExport("06", fmt, "MANUAL", fileName, targetDate, rows.size(), content, operator,
                "导出 06 分红参数报盘(" + fmt + ")");
    }

    @Override
    public Map<String, Object> importDividendParamOfd(String fileName, String content, String channelMode, String operator) {
        OfdDividendParamPort port = dividendParamPortProvider.getIfAvailable();
        if (port == null) {
            throw new ServiceException(500, "分红参数端口未就绪");
        }
        OfdFixedCodec.ParsedOfd parsed = OfdFixedCodec.parseOfdText(content, "06");
        List<Map<String, String>> rows = normalizePipeRows(parsed, OfdFixedCodec.SPEC_06);
        if (rows.isEmpty()) {
            throw new ServiceException(400, "OFD 06 分红参数报文未解析到有效记录");
        }

        int successCount = 0;
        int failedCount = 0;
        List<String> errors = new ArrayList<>();

        for (Map<String, String> row : rows) {
            String planNo = row.getOrDefault("PlanNo", "").trim();
            String fundCode = row.getOrDefault("FundCode", "").trim();
            try {
                BigDecimal divPerUnit = parseDec(row.get("DividendPerUnit"));
                if (divPerUnit == null || divPerUnit.compareTo(BigDecimal.ZERO) <= 0) {
                    failedCount++;
                    errors.add("分红方案 " + planNo + " 每份分红金额无效");
                    continue;
                }
                LocalDate recordDate = parseDateFlexible(row.get("RecordDate"), parsed.bizDate());
                LocalDate exDate = parseDateFlexible(row.get("ExDividendDate"), recordDate);
                LocalDate payDate = parseDateFlexible(row.get("DividendDate"), exDate.plusDays(1));
                int method = parseIntSafe(row.get("DefDividendMethod"), 0);
                String status = row.getOrDefault("PlanStatus", "ANNOUNCED");

                port.upsertDividendPlanFromOfd(new OfdDividendParamPort.DividendParamRecord(
                        planNo, fundCode, recordDate, exDate, payDate, divPerUnit, method, status), operator);
                successCount++;
            } catch (Exception ex) {
                failedCount++;
                errors.add("分红方案 " + planNo + "(" + fundCode + ") 导入异常: " + ex.getMessage());
            }
        }

        String status = failedCount == 0 ? "SUCCESS" : (successCount > 0 ? "PARTIAL" : "FAILED");
        String useName = StringUtils.hasText(fileName) ? fileName : "OFD_06_IMPORT_" + System.currentTimeMillis() + ".txt";
        String batchNo = nextBatchNo();
        String preview = errors.isEmpty() ? "全部分红参数已同步至分红方案表" : String.join("；", errors);
        String checksum = OfdFixedCodec.sha256Hex(OfdFixedCodec.encodeContentBytes(content, parsed.formatType()));
        saveLog(batchNo, "06", "IMPORT", parsed.formatType(), normalizeChannel(channelMode), useName,
                parsed.bizDate(), rows.size(), successCount, failedCount, status, checksum, preview,
                operator, "导入 06 分红参数(" + parsed.formatType() + ")");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileName", useName);
        res.put("formatType", parsed.formatType());
        res.put("recordCount", rows.size());
        res.put("successCount", successCount);
        res.put("failedCount", failedCount);
        res.put("status", status);
        res.put("errors", errors);
        return res;
    }

    // ==================== OFDINDEX 索引文件生成与校验 ====================

    @Override
    public Map<String, Object> exportOfdIndex(LocalDate bizDate, List<OfdFixedCodec.IndexEntry> entries,
                                              String format, String channelMode, String operator) {
        LocalDate targetDate = bizDate != null ? bizDate : LocalDate.now();
        String fmt = OfdFixedCodec.normalizeFormat(format);
        List<OfdFixedCodec.IndexEntry> useEntries = entries != null ? entries : List.of();
        String content = OfdFixedCodec.encodeIndexFile(DEFAULT_SENDER, DEFAULT_RECEIVER, targetDate, "001",
                useEntries, fmt);
        String compact = targetDate.format(OfdFixedCodec.COMPACT_DATE);
        String fileName = "OFDINDEX_" + compact + ".txt";
        return finalizeExport("IDX", OfdFixedCodec.FORMAT_INDEX, normalizeChannel(channelMode),
                fileName, targetDate, useEntries.size(), content, operator,
                "生成 OFDINDEX 索引文件(" + fmt + ")");
    }

    @Override
    public Map<String, Object> verifyOfdIndex(String indexContent, Map<String, byte[]> fileBytesByName) {
        List<OfdFixedCodec.IndexEntry> entries = OfdFixedCodec.parseIndexText(indexContent);
        int verified = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();
        for (OfdFixedCodec.IndexEntry entry : entries) {
            byte[] data = fileBytesByName != null ? fileBytesByName.get(entry.fileName()) : null;
            if (data == null) {
                failed++;
                errors.add("索引文件缺失数据文件: " + entry.fileName());
                continue;
            }
            if (entry.fileSizeBytes() > 0 && data.length != entry.fileSizeBytes()) {
                failed++;
                errors.add("文件字节数不匹配 " + entry.fileName() + ": expected=" + entry.fileSizeBytes() + ", actual=" + data.length);
                continue;
            }
            if (StringUtils.hasText(entry.checksum16())) {
                String actual16 = OfdFixedCodec.sha256Hex(data).substring(0, 16);
                if (!entry.checksum16().equalsIgnoreCase(actual16)) {
                    failed++;
                    errors.add("文件摘要校验失败 " + entry.fileName() + ": expected=" + entry.checksum16() + ", actual=" + actual16);
                    continue;
                }
            }
            verified++;
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("entryCount", entries.size());
        res.put("verifiedCount", verified);
        res.put("failedCount", failed);
        res.put("passed", failed == 0);
        res.put("entries", entries);
        res.put("errors", errors);
        return res;
    }

    @Override
    public Map<String, Object> dispatchApplyToExternalTa(LocalDate tradeDate, String endpointOverride, String operator) {
        String endpoint = StringUtils.hasText(endpointOverride)
                ? endpointOverride.trim() : externalTaProperties.getEndpointUrl();
        if (!StringUtils.hasText(endpoint)) {
            throw new ServiceException(400, "尚未配置外接 TA 网关地址（sam.ta.external.endpoint-url），请在环境变量注入或指定 endpoint");
        }
        if (endpoint.endsWith("/")) {
            endpoint = endpoint.substring(0, endpoint.length() - 1);
        }
        Map<String, Object> exported = exportApplyOfd(tradeDate, OfdFixedCodec.FORMAT_PIPE, operator);
        String ofd01Content = String.valueOf(exported.get("content"));
        String batchNo = String.valueOf(exported.get("batchNo"));

        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("merchantId", externalTaProperties.getMerchantId());
            body.put("batchNo", batchNo);
            body.put("fileName", exported.get("fileName"));
            body.put("bizDate", exported.get("bizDate"));
            body.put("recordCount", exported.get("recordCount"));
            body.put("content", ofd01Content);

            String rawBody = jsonMapper.writeValueAsString(body);
            String ts = String.valueOf(System.currentTimeMillis() / 1000L);
            int timeout = Math.max(3, externalTaProperties.getTimeoutSeconds());
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint + "/ofd/apply"))
                    .timeout(Duration.ofSeconds(timeout))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("X-Sam-Timestamp", ts)
                    .header("X-Sam-Merchant", externalTaProperties.getMerchantId());
            if (StringUtils.hasText(externalTaProperties.getHmacSecret())) {
                String sig = GatewayCryptoUtil.hmacSha256Hex(externalTaProperties.getHmacSecret(), ts + "\n" + rawBody);
                reqBuilder.header("X-Sam-Signature", "sha256=" + sig);
            }
            HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(timeout)).build();
            HttpResponse<String> response = client.send(
                    reqBuilder.POST(HttpRequest.BodyPublishers.ofString(rawBody)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ServiceException(502, "外接 TA 返回异常状态 HTTP " + response.statusCode());
            }
            JsonNode resp = jsonMapper.readTree(response.body());
            boolean accepted = resp.path("accepted").asBoolean(true);
            String confirmContent = resp.path("confirmContent").asString("");
            Map<String, Object> importOutcome = null;
            if (StringUtils.hasText(confirmContent)) {
                importOutcome = importConfirmOfd("EXT_TA_" + batchNo + "_02.txt", confirmContent, "HTTP", operator);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("batchNo", batchNo);
            result.put("accepted", accepted);
            result.put("recordCount", exported.get("recordCount"));
            result.put("extBatchRef", resp.path("extBatchRef").asString(""));
            result.put("autoImportedConfirm", importOutcome != null);
            result.put("importResult", importOutcome);
            return result;
        } catch (ServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ServiceException(502, "发送外接 TA 报文失败：" + ex.getMessage());
        }
    }

    @Override
    public PageResult<OfdExchangeLogDO> getLogPage(String fileType, String direction, int pageNo, int pageSize) {
        Page<OfdExchangeLogDO> page = ofdLogMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<OfdExchangeLogDO>()
                        .eq(StringUtils.hasText(fileType), OfdExchangeLogDO::getFileType, fileType)
                        .eq(StringUtils.hasText(direction), OfdExchangeLogDO::getDirection, direction)
                        .orderByDesc(OfdExchangeLogDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    // ==================== 内部辅助方法 ====================

    private Map<String, Object> finalizeExport(String fileType, String formatType, String channelMode,
                                               String fileName, LocalDate bizDate, int recordCount,
                                               String content, String operator, String remark) {
        byte[] rawBytes = OfdFixedCodec.encodeContentBytes(content, formatType);
        String checksum = OfdFixedCodec.sha256Hex(rawBytes);
        String batchNo = nextBatchNo();
        saveLog(batchNo, fileType, "EXPORT", formatType, channelMode, fileName, bizDate,
                recordCount, recordCount, 0, "SUCCESS", checksum, content, operator, remark);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileType", fileType);
        res.put("formatType", formatType);
        res.put("fileName", fileName);
        res.put("bizDate", bizDate.toString());
        res.put("recordCount", recordCount);
        res.put("byteSize", rawBytes.length);
        res.put("checksum", checksum);
        res.put("checksum16", checksum.substring(0, 16));
        res.put("content", content);
        res.put("contentBase64", Base64.getEncoder().encodeToString(rawBytes));
        return res;
    }

    private void saveLog(String batchNo, String fileType, String direction, String formatType, String channelMode,
                         String fileName, LocalDate bizDate, int recordCount, int successCount, int failedCount,
                         String status, String checksum, String preview, String operator, String remark) {
        OfdExchangeLogDO logDO = new OfdExchangeLogDO();
        logDO.setBatchNo(batchNo);
        logDO.setFileType(fileType);
        logDO.setDirection(direction);
        logDO.setFormatType(formatType);
        logDO.setChannelMode(channelMode);
        logDO.setFileName(fileName);
        logDO.setBizDate(bizDate);
        logDO.setRecordCount(recordCount);
        logDO.setSuccessCount(successCount);
        logDO.setFailedCount(failedCount);
        logDO.setStatus(status);
        logDO.setChecksum(checksum);
        logDO.setContentPreview(preview != null && preview.length() > 2000 ? preview.substring(0, 2000) : preview);
        logDO.setOperator(operator);
        logDO.setRemark(remark);
        logDO.setCreator(operator);
        logDO.setUpdater(operator);
        ofdExchangeManager.insertLogAtomically(logDO);
    }

    private record ConfirmRow(String orderNo, String fundCode, BigDecimal shares, long amountFen,
                              BigDecimal nav, long feeFen, String returnCode, String formatError) {
    }

    private List<ConfirmRow> extractConfirmRows(OfdFixedCodec.ParsedOfd parsed) {
        List<ConfirmRow> out = new ArrayList<>();
        if (OfdFixedCodec.FORMAT_FIXED_GBK.equals(parsed.formatType()) || !parsed.rows().isEmpty()) {
            for (Map<String, String> row : parsed.rows()) {
                try {
                    out.add(new ConfirmRow(
                            row.getOrDefault("AppSheetSerialNo", "").trim(),
                            row.getOrDefault("FundCode", "").trim(),
                            parseDec(row.get("ConfirmedVol")),
                            new BigDecimal(row.getOrDefault("ConfirmedAmount", "0").trim()).longValueExact(),
                            parseDec(row.get("NAV")),
                            new BigDecimal(row.getOrDefault("Fee", "0").trim()).longValueExact(),
                            row.getOrDefault("ReturnCode", "0000").trim(),
                            null
                    ));
                } catch (Exception ex) {
                    out.add(new ConfirmRow("", "", null, 0L, null, 0L, "", "定长解析失败: " + ex.getMessage()));
                }
            }
            return out;
        }
        for (String[] cols : parsed.rawPipeRows()) {
            if (cols.length >= 10) {
                try {
                    out.add(new ConfirmRow(
                            cols[0].trim(),
                            cols[2].trim(),
                            parseDec(cols[4]),
                            new BigDecimal(cols[5].trim()).longValueExact(),
                            parseDec(cols[6]),
                            new BigDecimal(cols[7].trim()).longValueExact(),
                            cols[8].trim(),
                            null
                    ));
                } catch (Exception ex) {
                    out.add(new ConfirmRow(cols[0].trim(), "", null, 0L, null, 0L, "", "格式解析失败: " + ex.getMessage()));
                }
            } else if (cols.length >= 6) {
                try {
                    out.add(new ConfirmRow(
                            cols[0].trim(),
                            "",
                            parseDec(cols[1]),
                            new BigDecimal(cols[2].trim()).longValueExact(),
                            parseDec(cols[3]),
                            new BigDecimal(cols[4].trim()).longValueExact(),
                            cols[5].trim(),
                            null
                    ));
                } catch (Exception ex) {
                    out.add(new ConfirmRow(cols[0].trim(), "", null, 0L, null, 0L, "", "格式解析失败: " + ex.getMessage()));
                }
            } else {
                out.add(new ConfirmRow("", "", null, 0L, null, 0L, "", "格式错误行: " + String.join("|", cols)));
            }
        }
        return out;
    }

    private record HoldingCheckRow(String accountId, String productCode, BigDecimal extShares,
                                   String errorType, String rawLine) {
    }

    private List<HoldingCheckRow> extractHoldingRows(OfdFixedCodec.ParsedOfd parsed) {
        List<HoldingCheckRow> out = new ArrayList<>();
        if (OfdFixedCodec.FORMAT_FIXED_GBK.equals(parsed.formatType()) || !parsed.rows().isEmpty()) {
            for (Map<String, String> row : parsed.rows()) {
                BigDecimal shares = parseDec(row.get("ConfirmedVol"));
                if (shares == null) {
                    out.add(new HoldingCheckRow("", "", null, "INVALID_SHARES", row.toString()));
                } else {
                    out.add(new HoldingCheckRow(
                            row.getOrDefault("TransactionAccountID", "").trim(),
                            row.getOrDefault("FundCode", "").trim(),
                            shares, null, ""));
                }
            }
            return out;
        }
        for (String[] cols : parsed.rawPipeRows()) {
            String raw = String.join("|", cols);
            if (cols.length < 3) {
                out.add(new HoldingCheckRow("", "", null, "FORMAT_ERROR", raw));
                continue;
            }
            BigDecimal shares = parseDec(cols[2]);
            if (shares == null) {
                out.add(new HoldingCheckRow("", "", null, "INVALID_SHARES", raw));
                continue;
            }
            out.add(new HoldingCheckRow(cols[0].trim(), cols[1].trim(), shares, null, raw));
        }
        return out;
    }

    private Long resolveCustomerId(String accountId) {
        if (!StringUtils.hasText(accountId)) {
            return null;
        }
        String trimmed = accountId.trim();
        if (trimmed.matches("^\\d+$")) {
            return Long.parseLong(trimmed);
        }
        CustomerDO customer = customerService.getByCustomerNo(trimmed);
        return customer != null ? customer.getId() : null;
    }

    private List<Map<String, String>> normalizePipeRows(OfdFixedCodec.ParsedOfd parsed, List<OfdFixedCodec.FieldSpec> specs) {
        if (!parsed.rows().isEmpty()) {
            return parsed.rows();
        }
        List<Map<String, String>> out = new ArrayList<>();
        for (String[] cols : parsed.rawPipeRows()) {
            Map<String, String> map = new LinkedHashMap<>();
            for (int i = 0; i < Math.min(cols.length, specs.size()); i++) {
                map.put(specs.get(i).name(), cols[i].trim());
            }
            out.add(map);
        }
        return out;
    }

    private String nextBatchNo() {
        String key = serialService.dateKey("OF");
        return key + serialService.nextFormatted(key, 8);
    }

    private static BigDecimal parseDec(String s) {
        try {
            return StringUtils.hasText(s) ? new BigDecimal(s.trim()) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static int parseIntSafe(String s, int def) {
        try {
            return StringUtils.hasText(s) ? Integer.parseInt(s.trim()) : def;
        } catch (Exception e) {
            return def;
        }
    }

    private static LocalDate parseDateFlexible(String s, LocalDate fallback) {
        if (!StringUtils.hasText(s)) {
            return fallback;
        }
        String t = s.trim();
        try {
            if (t.matches("^\\d{8}$")) {
                return LocalDate.parse(t, OfdFixedCodec.COMPACT_DATE);
            }
            return LocalDate.parse(t);
        } catch (Exception ex) {
            return fallback;
        }
    }

    private static String toCompactDateStr(LocalDate date, LocalDate fallback) {
        LocalDate d = date != null ? date : fallback;
        return d.format(OfdFixedCodec.COMPACT_DATE);
    }

    private static String normalizeChannel(String channelMode) {
        return StringUtils.hasText(channelMode) ? channelMode.trim().toUpperCase() : "MANUAL";
    }

    private static String safe(String v) {
        return v == null ? "" : v.trim();
    }
}
