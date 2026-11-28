package com.sam.invest.system.controller.bank.vo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class BankImportReqVO {

    /** 联行号文件文本：首行 NIBS 版本序列，此后每行 = 联行号 + 机构全称 */
    @NotBlank(message = "文件内容不能为空")
    private String content;
}
