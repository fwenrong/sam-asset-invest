package com.sam.invest.ta.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.holding.controller.vo.HoldingRespVO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.gateway.GatewayCryptoUtil;
import com.sam.invest.ta.dal.dataobject.OfdExchangeLogDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.OfdExchangeLogMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.trade.controller.vo.OrderCancelReqVO;
import com.sam.invest.trade.controller.vo.OrderPageReqVO;
import com.sam.invest.trade.controller.vo.OrderRespVO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 中登 OFD 报盘文件（01 申请报盘 / 02 确认回盘）生成与导入核对实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OfdExchangeServiceImpl implements OfdExchangeService {

    private static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final TradeOrderService tradeOrderService;
    private final TaService taService;
    private final HoldingService holdingService;
    private final ProductService productService;
    private final ExternalTaProperties externalTaProperties;
    private final TaConfirmMapper confirmMapper;
    private final OfdExchangeLogMapper ofdLogMapper;
    private final SerialService serialService;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Override
    public Map<String, Object> exportApplyOfd(LocalDate tradeDate, String operator) {
        LocalDate targetDate = tradeDate != null ? tradeDate : LocalDate.now();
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

        StringBuilder sb = new StringBuilder();
        String compact = targetDate.format(COMPACT_DATE);
        sb.append("OFDCFDAT\n20\nSAM001\nCSDSC\n").append(compact).append("\n001\n01\n");
        sb.append("AppSheetSerialNo|BusinessCode|FundCode|TransactionAccountID|ApplicationVol|ApplicationAmount|ApplyDate|Status\n");
        for (OrderRespVO o : candidates) {
            String bizCode = Integer.valueOf(0).equals(o.getBizType())
                    ? (Integer.valueOf(1).equals(o.getOrderKind()) ? "120" : "122")
                    : "124";
            sb.append(o.getOrderNo()).append('|')
                    .append(bizCode).append('|')
                    .append(o.getProductCode()).append('|')
                    .append(o.getCustomerId()).append('|')
                    .append(o.getShares() != null ? o.getShares().toPlainString() : "0").append('|')
                    .append(o.getAmount() != null ? o.getAmount() : 0L).append('|')
                    .append(o.getApplyDate()).append('|')
                    .append(o.getStatus()).append('\n');
        }
        sb.append(String.format("%08d\nOFDCFEND\n", candidates.size()));

        String fileName = "OFD_SAM001_CSDSC_" + compact + "_01.txt";
        String batchNo = nextBatchNo();
        saveLog(batchNo, "01", "EXPORT", fileName, targetDate, candidates.size(), candidates.size(), 0,
                "SUCCESS", sb.toString(), operator, "导出 01 申赎申请报盘");

        Map<String, Object> res = new HashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileName", fileName);
        res.put("bizDate", targetDate.toString());
        res.put("recordCount", candidates.size());
        res.put("content", sb.toString());
        return res;
    }

    @Override
    public Map<String, Object> exportConfirmOfd(LocalDate confirmDate, String operator) {
        LocalDate targetDate = confirmDate != null ? confirmDate : LocalDate.now();
        List<TaConfirmDO> confirms = confirmMapper.selectByConfirmDate(targetDate);
        String compact = targetDate.format(COMPACT_DATE);

        StringBuilder sb = new StringBuilder();
        sb.append("OFDCFDAT\n20\nCSDSC\nSAM001\n").append(compact).append("\n001\n02\n");
        sb.append("AppSheetSerialNo|TASerialNo|FundCode|TransactionAccountID|ConfirmedVol|ConfirmedAmount|NAV|Fee|ReturnCode|ConfirmDate\n");
        for (TaConfirmDO c : confirms) {
            sb.append(c.getOrderNo() != null ? c.getOrderNo() : c.getConfirmNo()).append('|')
                    .append(c.getConfirmNo()).append('|')
                    .append(c.getProductCode()).append('|')
                    .append(c.getCustomerId()).append('|')
                    .append(c.getConfirmShares().toPlainString()).append('|')
                    .append(c.getConfirmAmount()).append('|')
                    .append(c.getNav().toPlainString()).append('|')
                    .append(c.getFee() != null ? c.getFee() : 0L).append('|')
                    .append("0000").append('|')
                    .append(c.getConfirmDate()).append('\n');
        }
        sb.append(String.format("%08d\nOFDCFEND\n", confirms.size()));

        String fileName = "OFD_CSDSC_SAM001_" + compact + "_02.txt";
        String batchNo = nextBatchNo();
        saveLog(batchNo, "02", "EXPORT", fileName, targetDate, confirms.size(), confirms.size(), 0,
                "SUCCESS", sb.toString(), operator, "导出 02 份额确认回盘");

        Map<String, Object> res = new HashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileName", fileName);
        res.put("bizDate", targetDate.toString());
        res.put("recordCount", confirms.size());
        res.put("content", sb.toString());
        return res;
    }

    @Override
    public Map<String, Object> importConfirmOfd(String fileName, String content, String operator) {
        if (!StringUtils.hasText(content)) {
            throw new ServiceException(400, "OFD 回盘文件内容不能为空");
        }
        String[] rawLines = content.split("\\r?\\n");
        List<String> dataLines = new ArrayList<>();
        LocalDate bizDate = LocalDate.now();
        boolean sawHeader = false;
        boolean sawFooter = false;

        for (String r : rawLines) {
            String line = r.trim();
            if (line.isEmpty()) {
                continue;
            }
            if ("OFDCFDAT".equals(line)) {
                sawHeader = true;
                continue;
            }
            if ("OFDCFEND".equals(line)) {
                sawFooter = true;
                continue;
            }
            if (line.startsWith("AppSheetSerialNo") || line.matches("^\\d{8}$")) {
                if (line.matches("^\\d{8}$") && line.startsWith("20")) {
                    try {
                        bizDate = LocalDate.parse(line, COMPACT_DATE);
                    } catch (Exception ignored) {
                    }
                }
                continue;
            }
            if (line.contains("|") || line.contains(",")) {
                dataLines.add(line);
            }
        }
        if (sawHeader && !sawFooter) {
            throw new ServiceException(400, "OFD 回盘报文缺少结束标识 OFDCFEND");
        }
        if (dataLines.isEmpty()) {
            throw new ServiceException(400, "OFD 回盘文件未解析到有效确认明细行");
        }

        int successCount = 0;
        int failedCount = 0;
        List<String> errors = new ArrayList<>();

        for (String line : dataLines) {
            String[] cols = line.contains("|") ? line.split("\\|", -1) : line.split(",", -1);
            // 兼容导出格式(10列: orderNo|confirmNo|fund|cust|vol|amt|nav|fee|retCode|date) 或简版(6+列: orderNo|vol|amt|nav|fee|retCode|date)
            String orderNo = cols[0].trim();
            String returnCode;
            BigDecimal extVol = null;
            BigDecimal extNav = null;
            String extAmount;
            String extFee;
            if (cols.length >= 10) {
                extVol = parseDec(cols[4]);
                extNav = parseDec(cols[6]);
                extAmount = cols[5];
                extFee = cols[7];
                returnCode = cols[8].trim();
            } else if (cols.length >= 6) {
                extVol = parseDec(cols[1]);
                extNav = parseDec(cols[3]);
                extAmount = cols[2];
                extFee = cols[4];
                returnCode = cols[5].trim();
            } else {
                failedCount++;
                errors.add("格式错误行: " + line);
                continue;
            }

            try {
                TradeOrderDO order = tradeOrderService.getByOrderNo(orderNo);
                if (order == null) {
                    failedCount++;
                    errors.add("未找到系统订单号: " + orderNo);
                    continue;
                }
                if (!"0000".equals(returnCode) && !"0".equals(returnCode)) {
                    if (OrderStatusEnum.SUBMIT.name().equals(order.getStatus())) {
                        OrderCancelReqVO c = new OrderCancelReqVO();
                        c.setId(order.getId());
                        c.setReason("外接TA OFD回盘确认失败(" + returnCode + ")");
                        tradeOrderService.cancelOrder(c);
                    }
                    failedCount++;
                    errors.add("订单 " + orderNo + " 外接TA返回失败码 " + returnCode);
                    continue;
                }
                if (cols.length >= 10 && !cols[2].trim().equals(order.getProductCode())) {
                    throw new ServiceException(400, "OFD 回盘产品代码与订单不一致");
                }
                TaService.OfdConfirmation report = new TaService.OfdConfirmation(
                        extNav, extVol, new BigDecimal(extAmount.trim()).longValueExact(),
                        new BigDecimal(extFee.trim()).longValueExact());
                taService.confirmFromOfd(order.getId(), report, operator);
                successCount++;
            } catch (Exception ex) {
                failedCount++;
                errors.add("订单 " + orderNo + " 导入处理异常: " + ex.getMessage());
            }
        }

        String status = failedCount == 0 ? "SUCCESS" : (successCount > 0 ? "PARTIAL" : "FAILED");
        String useName = StringUtils.hasText(fileName) ? fileName : "OFD_IMPORT_" + System.currentTimeMillis() + ".txt";
        String batchNo = nextBatchNo();
        String preview = errors.isEmpty() ? "全部确认明细匹配并登记一致" : String.join("；", errors);
        saveLog(batchNo, "02", "IMPORT", useName, bizDate, dataLines.size(), successCount, failedCount,
                status, preview, operator, "导入 02 确认回盘");

        Map<String, Object> res = new HashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileName", useName);
        res.put("recordCount", dataLines.size());
        res.put("successCount", successCount);
        res.put("failedCount", failedCount);
        res.put("status", status);
        res.put("errors", errors);
        return res;
    }

    @Override
    public Map<String, Object> exportDividendOfd(LocalDate dividendDate, Long productId, String operator) {
        LocalDate targetDate = dividendDate != null ? dividendDate : LocalDate.now();
        List<TaConfirmDO> reinvests = confirmMapper.selectByConfirmDate(targetDate).stream()
                .filter(c -> Integer.valueOf(2).equals(c.getBizType())
                        && Integer.valueOf(0).equals(c.getStatus())
                        && (productId == null || productId.equals(c.getProductId())))
                .toList();
        String compact = targetDate.format(COMPACT_DATE);
        StringBuilder sb = new StringBuilder();
        sb.append("OFDCFDAT\n20\nCSDSC\nSAM001\n").append(compact).append("\n001\n03\n");
        sb.append("TASerialNo|FundCode|TransactionAccountID|DividendType|ReinvestVol|DividendAmountFen|NAV|ConfirmDate\n");
        for (TaConfirmDO c : reinvests) {
            sb.append(c.getConfirmNo()).append('|')
                    .append(c.getProductCode()).append('|')
                    .append(c.getCustomerId()).append('|')
                    .append("1").append('|')
                    .append(c.getConfirmShares().toPlainString()).append('|')
                    .append(c.getConfirmAmount()).append('|')
                    .append(c.getNav().toPlainString()).append('|')
                    .append(c.getConfirmDate()).append('\n');
        }
        sb.append(String.format("%08d\nOFDCFEND\n", reinvests.size()));

        String fileName = "OFD_CSDSC_SAM001_" + compact + "_03.txt";
        String batchNo = nextBatchNo();
        saveLog(batchNo, "03", "EXPORT", fileName, targetDate, reinvests.size(), reinvests.size(), 0,
                "SUCCESS", sb.toString(), operator, "导出 03 分红登记报盘");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileName", fileName);
        res.put("bizDate", targetDate.toString());
        res.put("recordCount", reinvests.size());
        res.put("content", sb.toString());
        return res;
    }

    @Override
    public Map<String, Object> reconcileHoldingOfd(String fileName, String content, String operator) {
        if (!StringUtils.hasText(content)) {
            throw new ServiceException(400, "OFD 04 持仓对账文件内容不能为空");
        }
        String[] rawLines = content.split("\\r?\\n");
        List<String> dataLines = new ArrayList<>();
        LocalDate bizDate = LocalDate.now();
        for (String r : rawLines) {
            String line = r.trim();
            if (line.isEmpty() || "OFDCFDAT".equals(line) || "OFDCFEND".equals(line)
                    || line.startsWith("TransactionAccountID") || line.startsWith("FundCode")) {
                continue;
            }
            if (line.matches("^\\d{8}$")) {
                if (line.startsWith("20")) {
                    try {
                        bizDate = LocalDate.parse(line, COMPACT_DATE);
                    } catch (Exception ignored) {
                    }
                }
                continue;
            }
            if (line.contains("|") || line.contains(",")) {
                dataLines.add(line);
            }
        }
        if (dataLines.isEmpty()) {
            throw new ServiceException(400, "OFD 04 文件未解析到有效持仓行");
        }

        Map<String, ProductDO> productByCode = productService.listActiveProducts().stream()
                .collect(Collectors.toMap(ProductDO::getProductCode, p -> p, (a, b) -> a));
        Map<String, BigDecimal> sysShareByKey = new HashMap<>();

        int matched = 0;
        int mismatch = 0;
        List<Map<String, Object>> discrepancies = new ArrayList<>();

        for (String line : dataLines) {
            String[] cols = line.contains("|") ? line.split("\\|", -1) : line.split(",", -1);
            if (cols.length < 3) {
                mismatch++;
                discrepancies.add(Map.of("type", "FORMAT_ERROR", "line", line));
                continue;
            }
            // 格式: customerId|productCode|extShares(|extFrozenShares)
            Long customerId;
            try {
                customerId = Long.parseLong(cols[0].trim());
            } catch (NumberFormatException ex) {
                mismatch++;
                discrepancies.add(Map.of("type", "FORMAT_ERROR", "line", line));
                continue;
            }
            String productCode = cols[1].trim();
            BigDecimal extShares = parseDec(cols[2]);
            if (extShares == null) {
                mismatch++;
                discrepancies.add(Map.of("type", "INVALID_SHARES", "line", line));
                continue;
            }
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
            if (sysShares.compareTo(extShares) == 0) {
                matched++;
            } else {
                mismatch++;
                Map<String, Object> diff = new LinkedHashMap<>();
                diff.put("customerId", customerId);
                diff.put("productCode", productCode);
                diff.put("extShares", extShares);
                diff.put("sysShares", sysShares);
                diff.put("diffShares", sysShares.subtract(extShares));
                discrepancies.add(diff);
            }
        }

        String status = mismatch == 0 ? "SUCCESS" : (matched > 0 ? "PARTIAL" : "FAILED");
        String useName = StringUtils.hasText(fileName) ? fileName : "OFD_HOLDING_04_" + System.currentTimeMillis() + ".txt";
        String batchNo = nextBatchNo();
        String preview = "OFD 04 持仓对账完成：一致=" + matched + "，差异=" + mismatch;
        saveLog(batchNo, "04", "IMPORT", useName, bizDate, dataLines.size(), matched, mismatch,
                status, preview, operator, "导入 04 外接TA持仓核对");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("batchNo", batchNo);
        res.put("fileName", useName);
        res.put("recordCount", dataLines.size());
        res.put("matchedCount", matched);
        res.put("mismatchCount", mismatch);
        res.put("status", status);
        res.put("discrepancies", discrepancies);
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
        Map<String, Object> exported = exportApplyOfd(tradeDate, operator);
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
                importOutcome = importConfirmOfd("EXT_TA_" + batchNo + "_02.txt", confirmContent, operator);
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

    private void saveLog(String batchNo, String fileType, String direction, String fileName,
                         LocalDate bizDate, int recordCount, int successCount, int failedCount,
                         String status, String preview, String operator, String remark) {
        OfdExchangeLogDO logDO = new OfdExchangeLogDO();
        logDO.setBatchNo(batchNo);
        logDO.setFileType(fileType);
        logDO.setDirection(direction);
        logDO.setFileName(fileName);
        logDO.setBizDate(bizDate);
        logDO.setRecordCount(recordCount);
        logDO.setSuccessCount(successCount);
        logDO.setFailedCount(failedCount);
        logDO.setStatus(status);
        logDO.setContentPreview(preview != null && preview.length() > 2000 ? preview.substring(0, 2000) : preview);
        logDO.setOperator(operator);
        logDO.setRemark(remark);
        logDO.setCreator(operator);
        logDO.setUpdater(operator);
        ofdLogMapper.insert(logDO);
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
}
