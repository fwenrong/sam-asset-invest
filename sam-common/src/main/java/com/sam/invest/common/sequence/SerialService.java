package com.sam.invest.common.sequence;

import com.sam.invest.common.dal.mysql.BizSerialMapper;
import com.sam.invest.common.util.SerialNoGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 单号服务：替代「count+1」竞态取号，并采用双 Buffer 异步预取（Leaf-Segment 模式）。
 *
 * <p>高并发优化：
 * <ul>
 *   <li>高频业务前缀（SG/SH/JK/FK/TA）步长提升至 {@value #HIGH_VOLUME_SEGMENT_SIZE}，
 *       千万级/日场景下大幅降低 DB {@code FOR UPDATE} 频率；</li>
 *   <li>每个 key 独立持锁（避免 {@code ConcurrentHashMap.compute} 锁住整个哈希桶），
 *       且当前号段消耗达 75% 时由虚拟线程异步预取下一号段，业务取号绝大多数情况下零 DB 等待。</li>
 * </ul>
 */
@Slf4j
@Service
public class SerialService {

    /** 默认号段步长；核心交易与单据前缀采用大步长支撑千万级吞吐 */
    private static final int DEFAULT_SEGMENT_SIZE = 1000;
    private static final int HIGH_VOLUME_SEGMENT_SIZE = 5000;
    private static final double PREFETCH_THRESHOLD = 0.75;

    private final BizSerialMapper serialMapper;
    private final TransactionTemplate transactionTemplate;

    /** 本地号段缓存：key → 双 Buffer 号段持有器 */
    private final ConcurrentHashMap<String, SegmentHolder> holders = new ConcurrentHashMap<>();

    private record Segment(AtomicLong cursor, long start, long max) {
        long size() {
            return max - start;
        }
    }

    private static final class SegmentHolder {
        final ReentrantLock lock = new ReentrantLock();
        final AtomicBoolean prefetching = new AtomicBoolean(false);
        volatile Segment current;
        volatile Segment next;
    }

    public SerialService(BizSerialMapper serialMapper, TransactionTemplate transactionTemplate) {
        this.serialMapper = serialMapper;
        this.transactionTemplate = transactionTemplate;
    }

    private int resolveSegmentSize(String key) {
        if (key.startsWith("SG") || key.startsWith("SH")
                || key.startsWith("JK") || key.startsWith("FK")
                || key.startsWith("TA") || key.startsWith("FT")
                || key.startsWith("ZH") || key.startsWith("DT")
                || key.startsWith("FM") || key.startsWith("MF")
                || key.startsWith("EO") || key.startsWith("CZ")
                || key.startsWith("OF") || key.startsWith("DZ")
                || key.startsWith("GW") || key.startsWith("YZ")
                || key.startsWith("SP") || key.startsWith("NC")
                || key.startsWith("MOCK")) {
            return HIGH_VOLUME_SEGMENT_SIZE;
        }
        return DEFAULT_SEGMENT_SIZE;
    }

    /** 取下一号并按宽度补零（如 width=8 → 00000042） */
    public String nextFormatted(String key, int width) {
        String s = Long.toString(next(key));
        if (s.length() >= width) {
            return s;
        }
        return "0".repeat(width - s.length()) + s;
    }

    /** 当日业务键：前缀 + yyMMdd（如 SG + 261128） */
    public String dateKey(String prefix) {
        return prefix + SerialNoGenerator.datePrefix();
    }

    /** 取下一号（内存号段无锁发放；达阈值异步预取下一段；耗尽时仅当前 key 加锁切换） */
    public long next(String key) {
        SegmentHolder holder = holders.computeIfAbsent(key, k -> new SegmentHolder());
        while (true) {
            Segment seg = holder.current;
            if (seg == null) {
                holder.lock.lock();
                try {
                    if (holder.current == null) {
                        holder.current = fetchSegment(key);
                    }
                    seg = holder.current;
                } finally {
                    holder.lock.unlock();
                }
            }

            long value = seg.cursor().incrementAndGet();
            if (value <= seg.max()) {
                // 超过 75% 且尚未预取时，异步预取下一号段（不阻塞业务线程）
                if (holder.next == null
                        && (value - seg.start()) >= seg.size() * PREFETCH_THRESHOLD
                        && holder.prefetching.compareAndSet(false, true)) {
                    triggerAsyncPrefetch(key, holder);
                }
                return value;
            }

            // 当前段已耗尽：按 key 加锁切换（优先切到已预取的 next，否则同步拉取）
            holder.lock.lock();
            try {
                if (holder.current == seg) {
                    if (holder.next != null) {
                        holder.current = holder.next;
                        holder.next = null;
                    } else {
                        holder.current = fetchSegment(key);
                    }
                }
            } finally {
                holder.lock.unlock();
            }
        }
    }

    private void triggerAsyncPrefetch(String key, SegmentHolder holder) {
        Thread.ofVirtual().name("serial-prefetch-" + key).start(() -> {
            try {
                Segment prefetched = fetchSegment(key);
                holder.lock.lock();
                try {
                    if (holder.next == null) {
                        holder.next = prefetched;
                    }
                } finally {
                    holder.lock.unlock();
                }
            } catch (Exception ex) {
                log.warn("[serial-prefetch] key={} failed, will fallback sync: {}", key, ex.getMessage());
            } finally {
                holder.prefetching.set(false);
            }
        });
    }

    /** 领取号段：短事务行锁（FOR UPDATE → 前移步长 → 回写），锁仅持数毫秒 */
    private Segment fetchSegment(String key) {
        int step = resolveSegmentSize(key);
        return transactionTemplate.execute(status -> {
            Long current = serialMapper.selectForUpdate(key);
            if (current == null) {
                serialMapper.insertIgnore(key);
                current = serialMapper.selectForUpdate(key);
                if (current == null) {
                    throw new IllegalStateException("号段初始化失败: " + key);
                }
            }
            long newMax = current + step;
            serialMapper.updateValue(key, newMax);
            return new Segment(new AtomicLong(current), current, newMax);
        });
    }
}
