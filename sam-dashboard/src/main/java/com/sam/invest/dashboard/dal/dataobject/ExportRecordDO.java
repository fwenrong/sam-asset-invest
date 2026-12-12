package com.sam.invest.dashboard.dal.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@TableName("export_record")
public class ExportRecordDO implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String exportNo;
    private String exportType;
    private String fileName;
    private String format;
    private String paramsJson;
    private Integer rowCount;
    private String fileSha256;
    private String orgCode;
    private String operator;
    private LocalDateTime createTime;
}
