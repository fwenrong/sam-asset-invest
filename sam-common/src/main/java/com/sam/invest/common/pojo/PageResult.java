package com.sam.invest.common.pojo;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 通用分页结果。
 */
@Data
public class PageResult<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    private long total;
    private List<T> list;

    public static <T> PageResult<T> of(long total, List<T> list) {
        PageResult<T> result = new PageResult<>();
        result.total = total;
        result.list = list;
        return result;
    }

    public static <T> PageResult<T> from(IPage<T> page) {
        return of(page.getTotal(), page.getRecords());
    }
}
