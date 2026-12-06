package com.sam.invest.ta.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
    private final TaConfirmMapper confirmMapper;
    private final OfdExchangeLogMapper ofdLogMapper;
    private final SerialService serialService;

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
        List<TaConfirmDO> confirms = confirmMapper.selectByConfirmDate(confirmDate);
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
            if (cols.length >= 10) {
                extVol = parseDec(cols[4]);
                extNav = parseDec(cols[6]);
                returnCode = cols[8].trim();
            } else if (cols.length >= 6) {
                extVol = parseDec(cols[1]);
                extNav = parseDec(cols[3]);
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
                if ((order.getBizType() == 0 && OrderStatusEnum.PAID.name().equals(order.getStatus()))
                        || (order.getBizType() == 1 && OrderStatusEnum.SUBMIT.name().equals(order.getStatus()))) {
                    TaConfirmDO confirmed = taService.confirmOrder(order.getId(), operator);
                    if (order.getBizType() == 0) {
                        taService.registerPurchase(order.getId(), operator);
                    }
                    if (extNav != null && confirmed.getNav() != null
                            && extNav.compareTo(confirmed.getNav()) != 0) {
                        errors.add("订单 " + orderNo + " 净值差异：OFD=" + extNav + ", 系统=" + confirmed.getNav());
                    }
                    successCount++;
                } else if (OrderStatusEnum.CONFIRMED.name().equals(order.getStatus()) && order.getBizType() == 0) {
                    taService.registerPurchase(order.getId(), operator);
                    successCount++;
                } else {
                    // 已登记/已完成订单执行一致性复核
                    TaConfirmDO existing = confirmMapper.selectByOrderId(order.getId());
                    if (existing != null && extVol != null && existing.getConfirmShares() != null
                            && extVol.subtract(existing.getConfirmShares()).abs().compareTo(new BigDecimal("0.01")) > 0) {
                        failedCount++;
                        errors.add("订单 " + orderNo + " 份额不一致：OFD=" + extVol + ", 系统=" + existing.getConfirmShares());
                    } else {
                        successCount++;
                    }
                }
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
