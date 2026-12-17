package com.sam.invest.ta.service;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.realtime.RealtimeEventCmd;
import com.sam.invest.ta.service.ofd.OfdFixedCodec;
import com.sam.invest.ta.service.ofd.OfdSftpGateway;
import com.sam.invest.ta.service.ofd.OfdSftpProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 中登 / 外接 TA SFTP 与前置机自动收发服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OfdSftpServiceImpl implements OfdSftpService {

    private final OfdSftpProperties properties;
    private final OfdSftpGateway sftpGateway;
    private final OfdExchangeService ofdExchangeService;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public Map<String, Object> getSftpStatus() {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("enabled", properties.isEnabled());
        res.put("mode", sftpGateway.channelModeTag());
        res.put("host", properties.getHost());
        res.put("port", properties.getPort());
        res.put("username", properties.getUsername());
        res.put("uploadDir", sftpGateway.isLocalDirMode() ? properties.getLocalStageDir() + "/upload" : properties.getRemoteUploadDir());
        res.put("downloadDir", sftpGateway.isLocalDirMode() ? properties.getLocalStageDir() + "/download" : properties.getRemoteDownloadDir());
        res.put("archiveDir", sftpGateway.isLocalDirMode() ? properties.getLocalStageDir() + "/archive" : properties.getRemoteArchiveDir());
        res.put("autoFormat", OfdFixedCodec.normalizeFormat(properties.getAutoFormat()));
        res.put("sendCron", properties.getSendCron());
        res.put("receiveCron", properties.getReceiveCron());
        try {
            List<String> pending = sftpGateway.listDownloadFileNames();
            res.put("reachable", true);
            res.put("pendingDownloadCount", pending.size());
            res.put("pendingDownloadFiles", pending);
        } catch (Exception ex) {
            res.put("reachable", false);
            res.put("pendingDownloadCount", 0);
            res.put("pendingDownloadFiles", List.of());
            res.put("statusMessage", ex.getMessage());
        }
        return res;
    }

    @Override
    public Map<String, Object> pushDailyBatch(LocalDate bizDate, boolean includeA1, boolean include01,
                                              boolean include03, String format, String operator) {
        LocalDate targetDate = bizDate != null ? bizDate : LocalDate.now();
        String fmt = OfdFixedCodec.normalizeFormat(
                StringUtils.hasText(format) ? format : properties.getAutoFormat());
        String op = StringUtils.hasText(operator) ? operator : "sftp-push";
        String channelTag = sftpGateway.channelModeTag();

        Map<String, byte[]> uploadFiles = new LinkedHashMap<>();
        List<OfdFixedCodec.IndexEntry> indexEntries = new ArrayList<>();
        List<Map<String, Object>> exportedSummaries = new ArrayList<>();

        if (includeA1) {
            Map<String, Object> a1 = ofdExchangeService.exportAccountOfd("OPEN", targetDate, fmt, op);
            collectExport(a1, uploadFiles, indexEntries, exportedSummaries);
        }
        if (include01) {
            Map<String, Object> apply = ofdExchangeService.exportApplyOfd(targetDate, fmt, op);
            collectExport(apply, uploadFiles, indexEntries, exportedSummaries);
        }
        if (include03) {
            Map<String, Object> div = ofdExchangeService.exportDividendOfd(targetDate, null, fmt, op);
            collectExport(div, uploadFiles, indexEntries, exportedSummaries);
        }

        Map<String, Object> idx = ofdExchangeService.exportOfdIndex(targetDate, indexEntries, fmt, channelTag, op);
        String idxFileName = String.valueOf(idx.get("fileName"));
        byte[] idxBytes = Base64.getDecoder().decode(String.valueOf(idx.get("contentBase64")));
        uploadFiles.put(idxFileName, idxBytes);

        sftpGateway.uploadFiles(uploadFiles);

        eventPublisher.publishEvent(RealtimeEventCmd.builder()
                .topic(RealtimeEventCmd.TOPIC_TA)
                .eventType("OFD_SFTP_PUSH")
                .severity(RealtimeEventCmd.SEV_INFO)
                .bizNo(String.valueOf(idx.get("batchNo")))
                .title("中登 OFD 报盘已推送（" + channelTag + "）")
                .detail("业务日 " + targetDate + "，推送数据文件 " + indexEntries.size() + " 个 + 索引 " + idxFileName)
                .targetPath("/ta")
                .build());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("bizDate", targetDate.toString());
        res.put("channelMode", channelTag);
        res.put("formatType", fmt);
        res.put("indexFileName", idxFileName);
        res.put("indexBatchNo", idx.get("batchNo"));
        res.put("uploadedFiles", new ArrayList<>(uploadFiles.keySet()));
        res.put("files", exportedSummaries);
        return res;
    }

    @Override
    public Map<String, Object> pullAndProcess(String operator) {
        String op = StringUtils.hasText(operator) ? operator : "sftp-pull";
        String channelTag = sftpGateway.channelModeTag();

        Map<String, byte[]> downloaded = sftpGateway.downloadAll();
        if (downloaded.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("channelMode", channelTag);
            empty.put("fileCount", 0);
            empty.put("processedCount", 0);
            empty.put("failedCount", 0);
            empty.put("archivedCount", 0);
            empty.put("results", List.of());
            return empty;
        }

        // 若存在 OFDINDEX* 文件，先校验索引文件完整性（文件齐全、字节大小与 SHA-256 摘要一致）
        List<String> indexFiles = new ArrayList<>();
        Map<String, byte[]> dataFiles = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : downloaded.entrySet()) {
            String upper = entry.getKey().toUpperCase(Locale.ROOT);
            if (upper.startsWith("OFDINDEX") || upper.contains("_INDEX")) {
                indexFiles.add(entry.getKey());
            } else {
                dataFiles.put(entry.getKey(), entry.getValue());
            }
        }

        for (String idxName : indexFiles) {
            String idxText = OfdFixedCodec.decodeContentBytes(downloaded.get(idxName));
            Map<String, Object> verify = ofdExchangeService.verifyOfdIndex(idxText, dataFiles);
            if (!Boolean.TRUE.equals(verify.get("passed"))) {
                String msg = "OFDINDEX 校验失败(" + idxName + "): " + verify.get("errors");
                eventPublisher.publishEvent(RealtimeEventCmd.builder()
                        .topic(RealtimeEventCmd.TOPIC_TA)
                        .eventType("OFD_INDEX_VERIFY_FAILED")
                        .severity(RealtimeEventCmd.SEV_CRITICAL)
                        .bizNo(idxName)
                        .title("中登 OFDINDEX 索引校验失败")
                        .detail(msg)
                        .targetPath("/ta")
                        .build());
                throw new ServiceException(400, msg);
            }
        }

        // 按业务依赖排序导入：05(净值) -> 06(分红参数) -> A2(账户确认) -> 02(交易确认) -> 04(持仓对账)
        List<Map.Entry<String, String>> ordered = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : dataFiles.entrySet()) {
            String text = OfdFixedCodec.decodeContentBytes(entry.getValue());
            String type = detectFileType(entry.getKey(), text);
            ordered.add(Map.entry(type + "::" + entry.getKey(), text));
        }
        ordered.sort((a, b) -> {
            String ta = a.getKey().substring(0, a.getKey().indexOf("::"));
            String tb = b.getKey().substring(0, b.getKey().indexOf("::"));
            return Integer.compare(priorityOf(ta), priorityOf(tb));
        });

        List<Map<String, Object>> results = new ArrayList<>();
        List<String> toArchive = new ArrayList<>();
        int processedCount = 0;
        int failedCount = 0;

        for (Map.Entry<String, String> item : ordered) {
            int sep = item.getKey().indexOf("::");
            String fileType = item.getKey().substring(0, sep);
            String fileName = item.getKey().substring(sep + 2);
            String content = item.getValue();
            try {
                Map<String, Object> outcome = switch (fileType) {
                    case "05" -> ofdExchangeService.importNavParamOfd(fileName, content, channelTag, op);
                    case "06" -> ofdExchangeService.importDividendParamOfd(fileName, content, channelTag, op);
                    case "A2", "08" -> ofdExchangeService.importAccountConfirmOfd(fileName, content, channelTag, op);
                    case "02" -> ofdExchangeService.importConfirmOfd(fileName, content, channelTag, op);
                    case "04" -> ofdExchangeService.reconcileHoldingOfd(fileName, content, channelTag, op);
                    default -> throw new ServiceException(400, "暂不支持自动导入的文件类型: " + fileType);
                };
                Map<String, Object> row = new LinkedHashMap<>(outcome);
                row.put("fileType", fileType);
                results.add(row);
                processedCount++;
                toArchive.add(fileName);
            } catch (Exception ex) {
                failedCount++;
                Map<String, Object> err = new LinkedHashMap<>();
                err.put("fileName", fileName);
                err.put("fileType", fileType);
                err.put("status", "FAILED");
                err.put("error", ex.getMessage());
                results.add(err);
                log.warn("[ofdSftpPull] file={} type={} import failed: {}", fileName, fileType, ex.getMessage());
            }
        }

        if (failedCount == 0 && !indexFiles.isEmpty()) {
            toArchive.addAll(indexFiles);
        }
        if (!toArchive.isEmpty()) {
            sftpGateway.archiveDownloadFiles(toArchive);
        }

        eventPublisher.publishEvent(RealtimeEventCmd.builder()
                .topic(RealtimeEventCmd.TOPIC_TA)
                .eventType("OFD_SFTP_PULL")
                .severity(failedCount > 0 ? RealtimeEventCmd.SEV_WARN : RealtimeEventCmd.SEV_INFO)
                .bizNo("PULL-" + LocalDate.now())
                .title("中登 OFD 自动接收完成（" + channelTag + "）")
                .detail("成功=" + processedCount + "，失败=" + failedCount + "，归档=" + toArchive.size())
                .targetPath("/ta")
                .build());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("channelMode", channelTag);
        res.put("indexVerified", !indexFiles.isEmpty());
        res.put("fileCount", dataFiles.size());
        res.put("processedCount", processedCount);
        res.put("failedCount", failedCount);
        res.put("archivedCount", toArchive.size());
        res.put("archivedFiles", toArchive);
        res.put("results", results);
        return res;
    }

    private void collectExport(Map<String, Object> exportRes,
                               Map<String, byte[]> uploadFiles,
                               List<OfdFixedCodec.IndexEntry> indexEntries,
                               List<Map<String, Object>> summaries) {
        String fileName = String.valueOf(exportRes.get("fileName"));
        String fileType = String.valueOf(exportRes.get("fileType"));
        int count = ((Number) exportRes.get("recordCount")).intValue();
        byte[] bytes = Base64.getDecoder().decode(String.valueOf(exportRes.get("contentBase64")));
        String checksum16 = String.valueOf(exportRes.get("checksum16"));

        uploadFiles.put(fileName, bytes);
        indexEntries.add(new OfdFixedCodec.IndexEntry(fileName, fileType, count, bytes.length, checksum16));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("batchNo", exportRes.get("batchNo"));
        summary.put("fileType", fileType);
        summary.put("fileName", fileName);
        summary.put("recordCount", count);
        summary.put("byteSize", bytes.length);
        summaries.add(summary);
    }

    private static String detectFileType(String fileName, String content) {
        try {
            OfdFixedCodec.ParsedOfd parsed = OfdFixedCodec.parseOfdText(content, "");
            if (StringUtils.hasText(parsed.fileType())) {
                return parsed.fileType().trim().toUpperCase(Locale.ROOT);
            }
        } catch (Exception ignored) {
        }
        String upper = fileName.toUpperCase(Locale.ROOT);
        if (upper.contains("_05")) return "05";
        if (upper.contains("_06")) return "06";
        if (upper.contains("_A2") || upper.contains("_08")) return "A2";
        if (upper.contains("_02")) return "02";
        if (upper.contains("_04")) return "04";
        return "02";
    }

    private static int priorityOf(String fileType) {
        return switch (fileType) {
            case "05" -> 1;
            case "06" -> 2;
            case "A2", "08" -> 3;
            case "02" -> 4;
            case "04" -> 5;
            default -> 9;
        };
    }
}
