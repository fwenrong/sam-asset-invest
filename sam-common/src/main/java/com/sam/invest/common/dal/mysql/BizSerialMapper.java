package com.sam.invest.common.dal.mysql;

import com.sam.invest.common.sequence.SerialService;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 单号号段 Mapper。
 *
 * <p>取号模式：事务内 {@code SELECT ... FOR UPDATE} 行锁读当前值 → 应用侧 +1 → UPDATE 回写，
 * 行锁持至事务提交。两步必须在同一事务/连接内（见 {@link SerialService}，@Transactional 保证），
 * 并发正确性由 InnoDB 行锁保证，多实例部署安全。
 * 单行热更新在 InnoDB 下可达数千 TPS，百万级订单/日余量充足；
 * 进一步降低行锁持有时长的演进方向：Redis INCR 取号 / 号段表批量领取。
 */
@Mapper
public interface BizSerialMapper {

    /** 行锁读取当前值（必须在事务内调用） */
    @Select("SELECT current_value FROM biz_serial WHERE serial_key = #{key} FOR UPDATE")
    Long selectForUpdate(@Param("key") String key);

    @Insert("INSERT IGNORE INTO biz_serial (serial_key, current_value) VALUES (#{key}, 0)")
    int insertIgnore(@Param("key") String key);

    @Update("UPDATE biz_serial SET current_value = #{value} WHERE serial_key = #{key}")
    int updateValue(@Param("key") String key, @Param("value") long value);
}
