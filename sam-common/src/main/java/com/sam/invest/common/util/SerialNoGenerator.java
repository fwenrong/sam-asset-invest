package com.sam.invest.common.util;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * 单据编号工具：前缀 + yyMMdd + N 位流水。
 *
 * <p>MVP 阶段按"日期前缀 + 当日计数"生成，唯一键兜底并发；
 * 生产演进方向：号段表 / Redis INCR / 雪花 ID。
 */
public final class SerialNoGenerator {

    private static final DateTimeFormatter PREFIX_FMT = DateTimeFormatter.ofPattern("yyMMdd");

    private SerialNoGenerator() {
    }

    /** 当日日期前缀，如 261115 */
    public static String datePrefix() {
        return LocalDate.now().format(PREFIX_FMT);
    }

    /** 前缀 + N 位流水，如 261150001（serial=1, width=4） */
    public static String dateSerial(int serial) {
        return datePrefix() + leftPad(serial, 4);
    }

    /** 前缀 + 指定宽度流水 */
    public static String dateSerial(int serial, int width) {
        return datePrefix() + leftPad(serial, width);
    }

    private static String leftPad(int value, int width) {
        String s = String.valueOf(value);
        if (s.length() >= width) {
            return s;
        }
        return "0".repeat(width - s.length()) + s;
    }
}
