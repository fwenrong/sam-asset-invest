package com.sam.invest.system.service.bank;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.system.controller.bank.vo.BankBranchVO;
import com.sam.invest.system.controller.bank.vo.BankHeadVO;
import com.sam.invest.system.dal.dataobject.BankBranchDO;
import com.sam.invest.system.dal.dataobject.BankSyncLogDO;
import com.sam.invest.system.dal.mysql.BankBranchMapper;
import com.sam.invest.system.dal.mysql.BankSyncLogMapper;
import com.sam.invest.system.service.BankBranchService;
import com.sam.invest.system.service.manager.SystemAdminManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 银行联行号实现（CNAPS 行号）。
 *
 * <p>数据格式（广发银行网银联行号文件，GBK 全量快照）：
 * 首行 {@code NIBS+日期+序号} 为数据版本；此后每行 = 12 位联行号 + 机构全称。
 *
 * <p>总行识别（行业惯例）：机构纯名称行——以 银行/总行/股份有限公司/有限责任公司/信用联社 结尾
 * 且不含 省/市/区/县/分行/支行/营业部 等分支标记；分支按「行别（联行号前 3 位）+
 * 总行简称前缀（法人名去掉 股份有限公司/总行 等后缀）」归属。
 *
 * <p>增量同步：文件版本与最近一次成功同步一致则跳过；否则在单事务内做差量——
 * 新增批量插入、名称/属性变更定向更新、文件中已移除的机构停用，全量对账可追溯（同步日志）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BankBranchServiceImpl implements BankBranchService {

    /** 法人机构名后缀（满足其一即视为总行候选） */
    private static final String[] HEAD_SUFFIXES = {"股份有限公司", "有限责任公司", "银行", "总行", "信用联社", "信用合作社", "联社"};
    /** 分支/非法人标记（含其一即排除总行候选） */
    private static final String[] BRANCH_MARKERS = {"省", "市", "区", "县", "旗", "盟", "分行", "支行", "营业", "分库", "支库", "口岸", "清算", "公司分公司"};

    private final BankBranchMapper branchMapper;
    private final BankSyncLogMapper syncLogMapper;
    private final SystemAdminManager systemAdminManager;

    @Value("${sam.bank.sync.url:https://ebank.cgbchina.com.cn/corporbank/superEbankNoDownload.jsp?pms=true}")
    private String syncUrl;

    @Value("${sam.bank.sync.read-timeout-seconds:120}")
    private long readTimeoutSeconds;

    @Override
    public long count() {
        return branchMapper.selectCount(null);
    }

    @Override
    public List<BankHeadVO> listHeads(String keyword, int limit) {
        List<BankBranchDO> rows = branchMapper.selectList(new LambdaQueryWrapper<BankBranchDO>()
                .eq(BankBranchDO::getIsHead, 1)
                .eq(BankBranchDO::getStatus, 0)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(BankBranchDO::getBankName, keyword)
                        .or().like(BankBranchDO::getBankNo, keyword.concat("%")))
                .orderByAsc(BankBranchDO::getBankCode)
                .orderByAsc(BankBranchDO::getBankNo)
                .last("LIMIT " + Math.min(Math.max(limit, 1), 100)));
        return rows.stream().map(r -> new BankHeadVO(r.getBankNo(), r.getBankName(), r.getBankCode())).toList();
    }

    @Override
    public List<BankBranchVO> listBranches(String headBankNo, String keyword, int limit) {
        BankBranchDO head = branchMapper.selectOne(new LambdaQueryWrapper<BankBranchDO>()
                .eq(BankBranchDO::getBankNo, headBankNo));
        if (head == null) {
            return List.of();
        }
        // 分支归属 = 同行别 + 总行简称前缀（如 313 组内数千家城商行各自独立归属）
        String prefix = StringUtils.hasText(head.getShortName()) ? head.getShortName() : head.getBankName();
        List<BankBranchDO> rows = branchMapper.selectList(new LambdaQueryWrapper<BankBranchDO>()
                .eq(BankBranchDO::getBankCode, head.getBankCode())
                .eq(BankBranchDO::getStatus, 0)
                .likeRight(BankBranchDO::getBankName, prefix)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(BankBranchDO::getBankName, keyword)
                        .or().like(BankBranchDO::getBankNo, keyword.concat("%")))
                .orderByAsc(BankBranchDO::getBankNo)
                .last("LIMIT " + Math.min(Math.max(limit, 1), 100)));
        return rows.stream().map(r -> new BankBranchVO(r.getBankNo(), r.getBankName())).toList();
    }

    @Override
    public String syncFromUrl(String triggerType) {
        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(15))
                    .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(syncUrl))
                    .timeout(Duration.ofSeconds(readTimeoutSeconds))
                    .GET()
                    .build();
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("下载失败 HTTP " + response.statusCode());
            }
            // 文件为 GBK 编码（响应头 charset=GBK）
            String content = new String(response.body(), Charset.forName("GBK"));
            return importText(content, triggerType);
        } catch (Exception ex) {
            log.error("[syncFromUrl] 联行号同步失败 trigger={}", triggerType, ex);
            saveLog(null, triggerType, 0, 0, 0, 0, false, "下载/解析失败: " + ex.getMessage(), 0);
            throw new IllegalStateException("联行号同步失败: " + ex.getMessage(), ex);
        }
    }

    @Override
    public String importText(String content, String triggerType) {
        long start = System.currentTimeMillis();
        String[] lines = content.split("\r?\n");
        String version = null;
        List<BankBranchDO> parsed = new ArrayList<>();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (version == null && trimmed.startsWith("NIBS")) {
                version = trimmed;
                continue;
            }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d{4,12})(.+)$").matcher(trimmed);
            if (m.matches()) {
                parsed.add(buildBranch(m.group(1), m.group(2).trim(), version));
            }
        }
        if (parsed.isEmpty()) {
            saveLog(version, triggerType, 0, 0, 0, 0, false, "文件内容为空或格式不符", 0);
            throw new IllegalStateException("文件内容为空或格式不符");
        }
        int changed = applySnapshot(version, parsed, triggerType);
        return "version=" + version + ", total=" + parsed.size() + ", changed=" + changed;
    }

    /** 增量落库：版本一致跳过；否则差量新增/更新/停用，单事务对账 */
    private int applySnapshot(String version, List<BankBranchDO> parsed, String triggerType) {
        long start = System.currentTimeMillis();
        BankSyncLogDO lastSuccess = syncLogMapper.selectOne(new LambdaQueryWrapper<BankSyncLogDO>()
                .eq(BankSyncLogDO::getSuccess, 1)
                .orderByDesc(BankSyncLogDO::getId)
                .last("LIMIT 1"));
        if (lastSuccess != null && Objects.equals(lastSuccess.getVersion(), version)) {
            saveLog(version, triggerType, parsed.size(), 0, 0, 0, true, "版本未变化，跳过同步", 0);
            return 0;
        }
        Map<String, BankBranchDO> existing = branchMapper.selectList(null).stream()
                .collect(Collectors.toMap(BankBranchDO::getBankNo, Function.identity(), (a, b) -> a));

        List<BankBranchDO> inserts = new ArrayList<>();
        List<BankBranchDO> updates = new ArrayList<>();
        List<BankBranchDO> disables = new ArrayList<>();
        Set<String> incomingNos = new HashSet<>();
        for (BankBranchDO row : parsed) {
            incomingNos.add(row.getBankNo());
            BankBranchDO old = existing.get(row.getBankNo());
            if (old == null) {
                row.setCreator(getUsernameOrSystem());
                row.setUpdater(getUsernameOrSystem());
                inserts.add(row);
            } else if (!Objects.equals(old.getBankName(), row.getBankName())
                    || !Objects.equals(old.getIsHead(), row.getIsHead())
                    || !Objects.equals(old.getShortName(), row.getShortName())) {
                old.setBankName(row.getBankName());
                old.setBankCode(row.getBankCode());
                old.setCityCode(row.getCityCode());
                old.setIsHead(row.getIsHead());
                old.setShortName(row.getShortName());
                old.setStatus(0);
                old.setSourceVersion(version);
                old.setUpdater(getUsernameOrSystem());
                updates.add(old);
            }
        }
        for (BankBranchDO old : existing.values()) {
            if (!incomingNos.contains(old.getBankNo()) && old.getStatus() == 0) {
                // 文件中已移除的机构：停用保留（历史单据引用可追溯）
                old.setStatus(1);
                old.setSourceVersion(version);
                old.setUpdater(getUsernameOrSystem());
                disables.add(old);
            }
        }

        int cost = (int) (System.currentTimeMillis() - start);
        BankSyncLogDO logRow = new BankSyncLogDO();
        logRow.setVersion(version);
        logRow.setTriggerType(triggerType);
        logRow.setTotalRows(parsed.size());
        logRow.setInsertedCount(inserts.size());
        logRow.setUpdatedCount(updates.size());
        logRow.setDisabledCount(disables.size());
        logRow.setSuccess(1);
        logRow.setMessage("增量同步完成");
        logRow.setCostMs(cost);
        systemAdminManager.applyBankBranchDiffAtomically(inserts, updates, disables, logRow);
        log.info("[applySnapshot] version={}, total={}, inserted={}, updated={}, disabled={}, cost={}ms",
                version, parsed.size(), inserts.size(), updates.size(), disables.size(), cost);
        return inserts.size() + updates.size() + disables.size();
    }

    private BankBranchDO buildBranch(String bankNo, String bankName, String version) {
        BankBranchDO row = new BankBranchDO();
        row.setBankNo(bankNo);
        row.setBankName(bankName);
        row.setBankCode(bankNo.length() >= 3 ? bankNo.substring(0, 3) : bankNo);
        row.setCityCode(bankNo.length() >= 8 ? bankNo.substring(3, 7) : null);
        boolean head = isHeadName(bankName);
        row.setIsHead(head ? 1 : 0);
        row.setShortName(head ? stripHeadSuffix(bankName) : null);
        row.setStatus(0);
        row.setSourceVersion(version);
        return row;
    }

    private boolean isHeadName(String name) {
        for (String suffix : HEAD_SUFFIXES) {
            if (name.endsWith(suffix)) {
                for (String marker : BRANCH_MARKERS) {
                    if (name.contains(marker)) {
                        return false;
                    }
                }
                return true;
            }
        }
        return false;
    }

    /** 法人简称：去掉 股份有限公司/总行 等后缀，用于分支前缀归属 */
    private String stripHeadSuffix(String name) {
        for (String suffix : new String[]{"股份有限公司", "有限责任公司", "总行"}) {
            if (name.endsWith(suffix) && name.length() > suffix.length()) {
                return name.substring(0, name.length() - suffix.length());
            }
        }
        return name;
    }

    private void saveLog(String version, String triggerType, int total, int inserted, int updated,
                         int disabled, boolean success, String message, int costMs) {
        BankSyncLogDO logRow = new BankSyncLogDO();
        logRow.setTriggerType(triggerType);
        logRow.setVersion(version);
        logRow.setTotalRows(total);
        logRow.setInsertedCount(inserted);
        logRow.setUpdatedCount(updated);
        logRow.setDisabledCount(disabled);
        logRow.setSuccess(success ? 1 : 0);
        logRow.setMessage(message);
        logRow.setCostMs(costMs);
        logRow.setCreator(getUsernameOrSystem());
        syncLogMapper.insert(logRow);
    }
}
