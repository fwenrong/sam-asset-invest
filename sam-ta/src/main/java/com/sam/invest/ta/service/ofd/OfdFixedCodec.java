package com.sam.invest.ta.service.ofd;

import com.sam.invest.common.exception.ServiceException;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 中登（CSDSC）开放式基金业务数据交换协议（OFD v2.0）定长 ASCII/GBK 与索引（OFDINDEX）编解码器。
 *
 * <p>同时向后兼容简化管道符 {@code |} / 逗号分隔格式，并在解析时自动识别报文格式（定长 GBK vs 分隔符）。
 * 定长字段按 GBK 字节宽度严格对齐：字符型 {@code C} 左对齐右补空格（切分不破半个汉字），
 * 数值型 {@code N} 右对齐左补零（隐含小数位）。
 */
public final class OfdFixedCodec {

    public static final Charset GBK = Charset.forName("GBK");
    public static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    public static final String FORMAT_FIXED_GBK = "FIXED_GBK";
    public static final String FORMAT_PIPE = "PIPE";
    public static final String FORMAT_INDEX = "INDEX";

    private OfdFixedCodec() {
    }

    public enum FieldKind {
        CHAR,
        NUMERIC
    }

    public record FieldSpec(String name, int byteLen, FieldKind kind, int scale) {
        public static FieldSpec c(String name, int byteLen) {
            return new FieldSpec(name, byteLen, FieldKind.CHAR, 0);
        }

        public static FieldSpec n(String name, int byteLen, int scale) {
            return new FieldSpec(name, byteLen, FieldKind.NUMERIC, scale);
        }
    }

    public record IndexEntry(String fileName, String fileType, int recordCount, long fileSizeBytes, String checksum16) {
    }

    public record ParsedOfd(
            String headerTag,
            String sender,
            String receiver,
            LocalDate bizDate,
            String batchSeq,
            String fileType,
            String formatType,
            List<Map<String, String>> rows,
            List<String[]> rawPipeRows
    ) {
    }

    // ==================== 中登标准各报文定长字段规格 ====================

    /** A1：基金/交易账户开户/销户/修改申请报盘 */
    public static final List<FieldSpec> SPEC_A1 = List.of(
            FieldSpec.c("AppSheetSerialNo", 24),
            FieldSpec.c("BusinessCode", 3),
            FieldSpec.c("TransactionAccountID", 17),
            FieldSpec.c("TAAccountID", 12),
            FieldSpec.c("InvestorName", 60),
            FieldSpec.c("IndividualOrInstitution", 1),
            FieldSpec.c("CertificateType", 1),
            FieldSpec.c("CertificateNo", 30),
            FieldSpec.c("MobileTelNo", 20),
            FieldSpec.c("ApplyDate", 8)
    );

    /** A2：基金/交易账户确认回盘 */
    public static final List<FieldSpec> SPEC_A2 = List.of(
            FieldSpec.c("AppSheetSerialNo", 24),
            FieldSpec.c("TASerialNo", 20),
            FieldSpec.c("BusinessCode", 3),
            FieldSpec.c("TransactionAccountID", 17),
            FieldSpec.c("TAAccountID", 12),
            FieldSpec.c("ReturnCode", 4),
            FieldSpec.c("ConfirmDate", 8),
            FieldSpec.c("ErrorDetail", 60)
    );

    /** 01：申赎交易申请报盘 */
    public static final List<FieldSpec> SPEC_01 = List.of(
            FieldSpec.c("AppSheetSerialNo", 24),
            FieldSpec.c("BusinessCode", 3),
            FieldSpec.c("FundCode", 6),
            FieldSpec.c("TransactionAccountID", 17),
            FieldSpec.n("ApplicationVol", 16, 2),
            FieldSpec.n("ApplicationAmount", 16, 0),
            FieldSpec.c("ApplyDate", 8),
            FieldSpec.c("Status", 12)
    );

    /** 02：申赎份额确认回盘 */
    public static final List<FieldSpec> SPEC_02 = List.of(
            FieldSpec.c("AppSheetSerialNo", 24),
            FieldSpec.c("TASerialNo", 20),
            FieldSpec.c("FundCode", 6),
            FieldSpec.c("TransactionAccountID", 17),
            FieldSpec.n("ConfirmedVol", 16, 2),
            FieldSpec.n("ConfirmedAmount", 16, 0),
            FieldSpec.n("NAV", 8, 4),
            FieldSpec.n("Fee", 16, 0),
            FieldSpec.c("ReturnCode", 4),
            FieldSpec.c("ConfirmDate", 8)
    );

    /** 03：分红登记报盘 */
    public static final List<FieldSpec> SPEC_03 = List.of(
            FieldSpec.c("TASerialNo", 20),
            FieldSpec.c("FundCode", 6),
            FieldSpec.c("TransactionAccountID", 17),
            FieldSpec.c("DividendType", 1),
            FieldSpec.n("ReinvestVol", 16, 2),
            FieldSpec.n("DividendAmountFen", 16, 0),
            FieldSpec.n("NAV", 8, 4),
            FieldSpec.c("ConfirmDate", 8)
    );

    /** 04：持仓对账报盘 */
    public static final List<FieldSpec> SPEC_04 = List.of(
            FieldSpec.c("TransactionAccountID", 17),
            FieldSpec.c("FundCode", 6),
            FieldSpec.n("ConfirmedVol", 16, 2),
            FieldSpec.n("FrozenVol", 16, 2)
    );

    /** 05：基金净值参数下发报盘 */
    public static final List<FieldSpec> SPEC_05 = List.of(
            FieldSpec.c("FundCode", 6),
            FieldSpec.c("FundName", 40),
            FieldSpec.n("NAV", 8, 4),
            FieldSpec.n("AccumulativeNAV", 8, 4),
            FieldSpec.n("Profit10k", 10, 4),
            FieldSpec.n("Annualized7d", 8, 4),
            FieldSpec.c("NavDate", 8),
            FieldSpec.c("FundStatus", 1)
    );

    /** 06：基金分红参数下发报盘 */
    public static final List<FieldSpec> SPEC_06 = List.of(
            FieldSpec.c("PlanNo", 24),
            FieldSpec.c("FundCode", 6),
            FieldSpec.c("RecordDate", 8),
            FieldSpec.c("ExDividendDate", 8),
            FieldSpec.c("DividendDate", 8),
            FieldSpec.n("DividendPerUnit", 10, 4),
            FieldSpec.c("DefDividendMethod", 1),
            FieldSpec.c("PlanStatus", 12)
    );

    /** IDX：OFDINDEX 索引行规格 */
    public static final List<FieldSpec> SPEC_IDX = List.of(
            FieldSpec.c("FileName", 64),
            FieldSpec.c("FileType", 4),
            FieldSpec.n("RecordCount", 8, 0),
            FieldSpec.n("FileSizeBytes", 12, 0),
            FieldSpec.c("Checksum", 16)
    );

    public static List<FieldSpec> specForType(String fileType) {
        if (fileType == null) {
            return List.of();
        }
        return switch (fileType.trim().toUpperCase()) {
            case "A1", "07" -> SPEC_A1;
            case "A2", "08" -> SPEC_A2;
            case "01" -> SPEC_01;
            case "02" -> SPEC_02;
            case "03" -> SPEC_03;
            case "04" -> SPEC_04;
            case "05" -> SPEC_05;
            case "06" -> SPEC_06;
            case "IDX", "INDEX" -> SPEC_IDX;
            default -> List.of();
        };
    }

    public static String normalizeFormat(String format) {
        if (!StringUtils.hasText(format)) {
            return FORMAT_PIPE;
        }
        String f = format.trim().toUpperCase();
        if ("FIXED".equals(f) || "FIXED_GBK".equals(f) || "GBK".equals(f) || "CSDSC".equals(f)) {
            return FORMAT_FIXED_GBK;
        }
        return FORMAT_PIPE;
    }

    // ==================== 编码方法 ====================

    public static String encodeFixedFile(String sender, String receiver, LocalDate bizDate, String batchSeq,
                                         String fileType, List<FieldSpec> specs, List<Map<String, String>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("OFDCFDAT\n");
        sb.append("20\n");
        sb.append(sender).append('\n');
        sb.append(receiver).append('\n');
        sb.append((bizDate != null ? bizDate : LocalDate.now()).format(COMPACT_DATE)).append('\n');
        sb.append(StringUtils.hasText(batchSeq) ? batchSeq : "001").append('\n');
        sb.append(fileType).append('\n');
        sb.append(String.format("%03d", specs.size())).append('\n');
        for (FieldSpec spec : specs) {
            sb.append(spec.name()).append('\n');
        }
        sb.append(String.format("%08d", rows.size())).append('\n');
        for (Map<String, String> row : rows) {
            sb.append(encodeFixedRow(specs, row)).append('\n');
        }
        sb.append("OFDCFEND\n");
        return sb.toString();
    }

    public static String encodePipeFile(String sender, String receiver, LocalDate bizDate, String batchSeq,
                                        String fileType, List<FieldSpec> specs, List<Map<String, String>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("OFDCFDAT\n20\n").append(sender).append('\n').append(receiver).append('\n')
                .append((bizDate != null ? bizDate : LocalDate.now()).format(COMPACT_DATE)).append('\n')
                .append(StringUtils.hasText(batchSeq) ? batchSeq : "001").append('\n')
                .append(fileType).append('\n');
        for (int i = 0; i < specs.size(); i++) {
            if (i > 0) {
                sb.append('|');
            }
            sb.append(specs.get(i).name());
        }
        sb.append('\n');
        for (Map<String, String> row : rows) {
            for (int i = 0; i < specs.size(); i++) {
                if (i > 0) {
                    sb.append('|');
                }
                String v = row.getOrDefault(specs.get(i).name(), "");
                sb.append(v != null ? v : "");
            }
            sb.append('\n');
        }
        sb.append(String.format("%08d\nOFDCFEND\n", rows.size()));
        return sb.toString();
    }

    public static String encodeIndexFile(String sender, String receiver, LocalDate bizDate, String batchSeq,
                                         List<IndexEntry> entries, String format) {
        String fmt = normalizeFormat(format);
        String compact = (bizDate != null ? bizDate : LocalDate.now()).format(COMPACT_DATE);
        String seq = StringUtils.hasText(batchSeq) ? batchSeq : "001";
        StringBuilder sb = new StringBuilder();
        sb.append("OFDCFIDX\n20\n").append(sender).append('\n').append(receiver).append('\n')
                .append(compact).append('\n').append(seq).append('\n')
                .append(String.format("%03d", entries.size())).append('\n');
        if (FORMAT_FIXED_GBK.equals(fmt)) {
            for (IndexEntry e : entries) {
                Map<String, String> row = Map.of(
                        "FileName", safe(e.fileName()),
                        "FileType", safe(e.fileType()),
                        "RecordCount", String.valueOf(e.recordCount()),
                        "FileSizeBytes", String.valueOf(e.fileSizeBytes()),
                        "Checksum", safe(e.checksum16())
                );
                sb.append(encodeFixedRow(SPEC_IDX, row)).append('\n');
            }
        } else {
            sb.append("FileName|FileType|RecordCount|FileSizeBytes|Checksum\n");
            for (IndexEntry e : entries) {
                sb.append(safe(e.fileName())).append('|')
                        .append(safe(e.fileType())).append('|')
                        .append(e.recordCount()).append('|')
                        .append(e.fileSizeBytes()).append('|')
                        .append(safe(e.checksum16())).append('\n');
            }
        }
        sb.append("OFDCFEND\n");
        return sb.toString();
    }

    public static String encodeFixedRow(List<FieldSpec> specs, Map<String, String> values) {
        byte[] record = new byte[totalByteWidth(specs)];
        int offset = 0;
        for (FieldSpec spec : specs) {
            String raw = values != null ? values.get(spec.name()) : null;
            byte[] fieldBytes = formatFixedFieldBytes(spec, raw);
            System.arraycopy(fieldBytes, 0, record, offset, spec.byteLen());
            offset += spec.byteLen();
        }
        return new String(record, GBK);
    }

    public static byte[] formatFixedFieldBytes(FieldSpec spec, String rawValue) {
        if (spec.kind() == FieldKind.NUMERIC) {
            String digits = formatNumericImplied(rawValue, spec.byteLen(), spec.scale());
            return digits.getBytes(GBK);
        }
        return padRightGbkBytes(rawValue, spec.byteLen());
    }

    public static String formatNumericImplied(String rawValue, int width, int scale) {
        BigDecimal num = BigDecimal.ZERO;
        if (StringUtils.hasText(rawValue)) {
            try {
                num = new BigDecimal(rawValue.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        if (num.signum() < 0) {
            num = num.abs();
        }
        BigDecimal scaled = scale > 0
                ? num.setScale(scale, RoundingMode.HALF_UP).movePointRight(scale)
                : num.setScale(0, RoundingMode.HALF_UP);
        String digits = scaled.toPlainString();
        if (digits.length() > width) {
            return digits.substring(digits.length() - width);
        }
        return "0".repeat(width - digits.length()) + digits;
    }

    public static byte[] padRightGbkBytes(String value, int byteLen) {
        byte[] out = new byte[byteLen];
        for (int i = 0; i < byteLen; i++) {
            out[i] = ' ';
        }
        if (!StringUtils.hasText(value)) {
            return out;
        }
        String sanitized = value.replace('\r', ' ').replace('\n', ' ');
        byte[] src = sanitized.getBytes(GBK);
        if (src.length <= byteLen) {
            System.arraycopy(src, 0, out, 0, src.length);
            return out;
        }
        // 按字符逐个累加 GBK 字节长度，避免截断双字节汉字产生乱码
        int pos = 0;
        for (int i = 0; i < sanitized.length(); i++) {
            byte[] chBytes = sanitized.substring(i, i + 1).getBytes(GBK);
            if (pos + chBytes.length > byteLen) {
                break;
            }
            System.arraycopy(chBytes, 0, out, pos, chBytes.length);
            pos += chBytes.length;
        }
        return out;
    }

    public static int totalByteWidth(List<FieldSpec> specs) {
        int sum = 0;
        for (FieldSpec spec : specs) {
            sum += spec.byteLen();
        }
        return sum;
    }

    // ==================== 解码方法（自动识别定长 GBK 与管道符格式） ====================

    public static ParsedOfd parseOfdText(String content, String fallbackFileType) {
        if (!StringUtils.hasText(content)) {
            throw new ServiceException(400, "OFD 报盘文件内容不能为空");
        }
        String[] rawLines = content.split("\\r?\\n");
        List<String> lines = new ArrayList<>();
        for (String r : rawLines) {
            if (!r.trim().isEmpty()) {
                lines.add(r);
            }
        }
        if (lines.isEmpty()) {
            throw new ServiceException(400, "OFD 报盘文件无有效内容");
        }

        String headerTag = "";
        String sender = "";
        String receiver = "";
        LocalDate bizDate = LocalDate.now();
        String batchSeq = "001";
        String fileType = fallbackFileType;

        int cursor = 0;
        String first = lines.get(0).trim();
        boolean sawHeader = "OFDCFDAT".equals(first) || "OFDCFIDX".equals(first);
        if (sawHeader) {
            headerTag = first;
            cursor = 1;
            // 标准头最多包含：version(20), sender, receiver, yyyyMMdd, batchSeq, fileType
            if (cursor < lines.size() && lines.get(cursor).trim().matches("^\\d{2}$")) {
                cursor++;
            }
            if (cursor < lines.size() && !looksLikeDataOrMeta(lines.get(cursor))) {
                sender = lines.get(cursor++).trim();
            }
            if (cursor < lines.size() && !looksLikeDataOrMeta(lines.get(cursor))) {
                receiver = lines.get(cursor++).trim();
            }
            if (cursor < lines.size() && lines.get(cursor).trim().matches("^\\d{8}$")) {
                bizDate = parseCompactDate(lines.get(cursor++).trim(), bizDate);
            }
            if (cursor < lines.size() && lines.get(cursor).trim().matches("^\\d{3}$")) {
                // 检查下一行是否是 2 位文件类型（若本行是 batchSeq，下一行是 fileType）
                if (cursor + 1 < lines.size() && lines.get(cursor + 1).trim().matches("^[A-Za-z0-9]{2}$")) {
                    batchSeq = lines.get(cursor++).trim();
                    fileType = lines.get(cursor++).trim().toUpperCase();
                } else if ("OFDCFIDX".equals(headerTag)) {
                    batchSeq = lines.get(cursor++).trim();
                    fileType = "IDX";
                }
            } else if (cursor < lines.size() && lines.get(cursor).trim().matches("^[A-Za-z0-9]{2}$")) {
                fileType = lines.get(cursor++).trim().toUpperCase();
            }
        }

        // 检查是否是标准定长格式：存在 3 位字段数声明，或 IDX 含 3 位文件数后接定长行
        boolean isFixed = false;
        List<FieldSpec> activeSpecs = specForType(fileType);
        if (sawHeader && "OFDCFIDX".equals(headerTag)) {
            if (cursor < lines.size() && lines.get(cursor).trim().matches("^\\d{3}$")) {
                cursor++;
            }
            if (cursor < lines.size() && !lines.get(cursor).contains("|") && !lines.get(cursor).contains(",")) {
                isFixed = true;
            }
        } else if (sawHeader && cursor < lines.size() && lines.get(cursor).trim().matches("^\\d{3}$")) {
            int declaredFields = Integer.parseInt(lines.get(cursor).trim());
            cursor++;
            List<String> declaredNames = new ArrayList<>();
            for (int i = 0; i < declaredFields && cursor < lines.size(); i++) {
                String candidate = lines.get(cursor).trim();
                if ("OFDCFEND".equals(candidate) || candidate.matches("^\\d{8}$")) {
                    break;
                }
                declaredNames.add(candidate);
                cursor++;
            }
            if (cursor < lines.size() && lines.get(cursor).trim().matches("^\\d{8}$")) {
                cursor++;
            }
            isFixed = true;
            if (activeSpecs.isEmpty() && !declaredNames.isEmpty()) {
                // 未命中预置规格时保留字段名提示
                isFixed = false;
            }
        }

        List<Map<String, String>> parsedRows = new ArrayList<>();
        List<String[]> rawPipeRows = new ArrayList<>();
        boolean sawFooter = false;

        for (int i = cursor; i < lines.size(); i++) {
            String raw = lines.get(i);
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if ("OFDCFEND".equals(trimmed)) {
                sawFooter = true;
                break;
            }
            if (trimmed.matches("^\\d{8}$")) {
                // 可能是记录条数汇总行或简版头中的日期行
                if (trimmed.startsWith("20") && i <= 2) {
                    bizDate = parseCompactDate(trimmed, bizDate);
                }
                continue;
            }
            if (trimmed.startsWith("AppSheetSerialNo|") || trimmed.startsWith("TASerialNo|")
                    || trimmed.startsWith("TransactionAccountID|") || trimmed.startsWith("FundCode|")
                    || trimmed.startsWith("PlanNo|") || trimmed.startsWith("FileName|")) {
                continue;
            }

            if (isFixed && !activeSpecs.isEmpty() && !raw.contains("|")) {
                Map<String, String> row = decodeFixedRow(raw, activeSpecs);
                parsedRows.add(row);
            } else if (trimmed.contains("|") || trimmed.contains(",")) {
                String[] cols = trimmed.contains("|") ? trimmed.split("\\|", -1) : trimmed.split(",", -1);
                rawPipeRows.add(cols);
                if (!activeSpecs.isEmpty() && cols.length >= activeSpecs.size()) {
                    Map<String, String> map = new LinkedHashMap<>();
                    for (int k = 0; k < activeSpecs.size(); k++) {
                        map.put(activeSpecs.get(k).name(), cols[k].trim());
                    }
                    parsedRows.add(map);
                }
            }
        }

        if (sawHeader && !sawFooter) {
            throw new ServiceException(400, "OFD 报文缺少结束标识 OFDCFEND");
        }

        return new ParsedOfd(
                headerTag, sender, receiver, bizDate, batchSeq, fileType,
                isFixed ? FORMAT_FIXED_GBK : FORMAT_PIPE,
                parsedRows, rawPipeRows
        );
    }

    public static Map<String, String> decodeFixedRow(String rawLine, List<FieldSpec> specs) {
        byte[] bytes = rawLine.getBytes(GBK);
        int expected = totalByteWidth(specs);
        if (bytes.length < expected) {
            throw new ServiceException(400, "定长 OFD 记录字节长度不足：期望 " + expected + " 字节，实际 " + bytes.length + " 字节");
        }
        Map<String, String> row = new LinkedHashMap<>();
        int offset = 0;
        for (FieldSpec spec : specs) {
            String rawVal = new String(bytes, offset, spec.byteLen(), GBK).trim();
            if (spec.kind() == FieldKind.NUMERIC) {
                row.put(spec.name(), decodeNumericImplied(rawVal, spec.scale()));
            } else {
                row.put(spec.name(), rawVal);
            }
            offset += spec.byteLen();
        }
        return row;
    }

    public static String decodeNumericImplied(String rawVal, int scale) {
        if (!StringUtils.hasText(rawVal)) {
            return scale > 0 ? BigDecimal.ZERO.setScale(scale, RoundingMode.UNNECESSARY).toPlainString() : "0";
        }
        String clean = rawVal.trim();
        if (clean.contains(".")) {
            return new BigDecimal(clean).toPlainString();
        }
        BigDecimal bd = new BigDecimal(clean);
        if (scale > 0) {
            return bd.movePointLeft(scale).setScale(scale, RoundingMode.HALF_UP).toPlainString();
        }
        return bd.toPlainString();
    }

    public static List<IndexEntry> parseIndexText(String content) {
        ParsedOfd parsed = parseOfdText(content, "IDX");
        List<IndexEntry> result = new ArrayList<>();
        if (!parsed.rows().isEmpty()) {
            for (Map<String, String> row : parsed.rows()) {
                result.add(new IndexEntry(
                        row.getOrDefault("FileName", ""),
                        row.getOrDefault("FileType", ""),
                        parseIntSafe(row.get("RecordCount")),
                        parseLongSafe(row.get("FileSizeBytes")),
                        row.getOrDefault("Checksum", "")
                ));
            }
            return result;
        }
        for (String[] cols : parsed.rawPipeRows()) {
            if (cols.length >= 4) {
                result.add(new IndexEntry(
                        cols[0].trim(),
                        cols[1].trim(),
                        parseIntSafe(cols[2].trim()),
                        parseLongSafe(cols[3].trim()),
                        cols.length >= 5 ? cols[4].trim() : ""
                ));
            }
        }
        return result;
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    public static byte[] encodeContentBytes(String content, String format) {
        if (content == null) {
            return new byte[0];
        }
        return FORMAT_FIXED_GBK.equals(normalizeFormat(format))
                ? content.getBytes(GBK)
                : content.getBytes(StandardCharsets.UTF_8);
    }

    public static String decodeContentBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        String gbk = new String(bytes, GBK);
        // 若按 UTF-8 解码完全无替换符且含中文字符但 GBK 中出现了乱码特征，先优先看头部：
        // 标准 OFD 均以 ASCII OFDCFDAT / OFDCFIDX 开头，若指定了 3 位字段长度则按 GBK，否则看 UTF-8 合法性
        String utf8 = new String(bytes, StandardCharsets.UTF_8);
        if (java.util.Arrays.equals(utf8.getBytes(StandardCharsets.UTF_8), bytes) && !isFixedFormatHeader(gbk)) {
            return utf8;
        }
        return gbk;
    }

    private static boolean isFixedFormatHeader(String text) {
        String[] lines = text.split("\\r?\\n", 10);
        return lines.length >= 8 && ("OFDCFDAT".equals(lines[0].trim()) || "OFDCFIDX".equals(lines[0].trim()))
                && (lines[6].trim().matches("^\\d{3}$") || lines[7].trim().matches("^\\d{3}$"));
    }

    private static boolean looksLikeDataOrMeta(String line) {
        String t = line.trim();
        return t.contains("|") || t.contains(",") || "OFDCFEND".equals(t)
                || t.matches("^\\d{8}$") || t.matches("^\\d{3}$");
    }

    private static LocalDate parseCompactDate(String s, LocalDate fallback) {
        try {
            return LocalDate.parse(s, COMPACT_DATE);
        } catch (Exception ex) {
            return fallback;
        }
    }

    private static int parseIntSafe(String s) {
        try {
            return StringUtils.hasText(s) ? Integer.parseInt(s.trim()) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static long parseLongSafe(String s) {
        try {
            return StringUtils.hasText(s) ? Long.parseLong(s.trim()) : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String safe(String v) {
        return v == null ? "" : v.trim();
    }
}
