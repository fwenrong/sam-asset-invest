package com.sam.invest.settlement.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.settlement.dal.dataobject.FinVoucherEntryDO;
import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface FinVoucherEntryMapper extends BaseMapper<FinVoucherEntryDO> {

    @Data
    class TrialBalanceRow {
        private String subjectCode;
        private String subjectName;
        private Long debitTotal;
        private Long creditTotal;
        private Long entryCount;
    }

    default boolean existsBySourceAndType(String sourceBizNo, String voucherType) {
        return selectCount(new LambdaQueryWrapper<FinVoucherEntryDO>()
                .eq(FinVoucherEntryDO::getSourceBizNo, sourceBizNo)
                .eq(FinVoucherEntryDO::getVoucherType, voucherType)) > 0;
    }

    @Select("""
            SELECT subject_code AS subjectCode,
                   MAX(subject_name) AS subjectName,
                   COALESCE(SUM(CASE WHEN dc_flag = 'D' THEN amount ELSE 0 END), 0) AS debitTotal,
                   COALESCE(SUM(CASE WHEN dc_flag = 'C' THEN amount ELSE 0 END), 0) AS creditTotal,
                   COUNT(*) AS entryCount
            FROM fin_voucher_entry
            WHERE deleted = 0
              AND book_code = #{bookCode}
              AND (#{beginDate} IS NULL OR biz_date >= #{beginDate})
              AND (#{endDate} IS NULL OR biz_date <= #{endDate})
            GROUP BY subject_code
            ORDER BY subject_code ASC
            """)
    List<TrialBalanceRow> aggregateTrialBalance(@Param("bookCode") String bookCode,
                                                @Param("beginDate") LocalDate beginDate,
                                                @Param("endDate") LocalDate endDate);
}
