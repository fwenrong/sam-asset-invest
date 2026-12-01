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
 * <p>号段模式（见 {@link SerialService}）：短事务内 FOR UPDATE 读当前值 → 整体前移一个
 * 号段步长（200）→ 回写，行锁仅持领取瞬间；业务取号在应用内存号段内无锁发放。
 * 并发正确性由 InnoDB 行锁保证，多实例部署安全（各实例号段互斥领取、不重叠）。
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
