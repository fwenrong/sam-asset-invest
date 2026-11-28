package com.sam.invest.common.sequence;

import com.sam.invest.common.dal.mysql.BizSerialMapper;
import com.sam.invest.common.util.SerialNoGenerator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 单号服务：替代「count+1」竞态取号。
 *
 * <p>取号模式：事务内 {@code SELECT ... FOR UPDATE} 行锁读当前值 → +1 → UPDATE 回写，
 * 行锁持至事务提交——并发取号在 biz_serial 行上串行化，<b>绝对唯一、多实例安全</b>。
 * 两个入口均为 @Transactional(REQUIRED)：调用方已有事务时加入同一事务/连接
 * （FOR UPDATE 必须与回写同连接才原子）；无事务调用时自动开启短事务。
 *
 * <p>吞吐：取号使并发下单在 biz_serial 行上短暂串行（单行行锁，持锁约等于下单事务时长）。
 * 百万级订单/日 ≈ 峰值数百 TPS，InnoDB 单行热更新实测数千 TPS，余量充足；
 * 进一步演进的选项：Redis INCR 取号（无 DB 行锁）或号段表批量领取（降低 DB 往返）。
 * 单号键含业务日期（如 SG261128），自然按日重置。
 */
@Service
public class SerialService {

    private final BizSerialMapper serialMapper;

    public SerialService(BizSerialMapper serialMapper) {
        this.serialMapper = serialMapper;
    }

    /** 取下一号并按宽度补零（如 width=5 → 00042） */
    @Transactional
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

    /** 取下一号（事务内行锁步进；自调用复用入口事务） */
    @Transactional
    public long next(String key) {
        Long current = serialMapper.selectForUpdate(key);
        if (current == null) {
            // 新业务日/新前缀：初始化行（并发首建以主键兜底），再行锁读取
            serialMapper.insertIgnore(key);
            current = serialMapper.selectForUpdate(key);
            if (current == null) {
                throw new IllegalStateException("号段初始化失败: " + key);
            }
        }
        long nextValue = current + 1;
        serialMapper.updateValue(key, nextValue);
        return nextValue;
    }
}
