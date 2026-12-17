package com.sam.invest.ta.service.ofd;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 中登 / 外接 TA SFTP 与前置机共享目录自动收发配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "sam.ta.sftp")
public class OfdSftpProperties {

    /** 是否开启定时自动收发 */
    private boolean enabled = false;

    /** 传输模式：SFTP（标准 SSH SFTP 协议）或 LOCAL_DIR（前置机共享挂载目录） */
    private String mode = "SFTP";

    private String host = "127.0.0.1";
    private int port = 22;
    private String username = "";
    private String password = "";
    private String privateKeyPath = "";

    private String remoteUploadDir = "/upload";
    private String remoteDownloadDir = "/download";
    private String remoteArchiveDir = "/archive";

    /** 当 mode=LOCAL_DIR 时的根目录（内部自动分 upload / download / archive 子目录） */
    private String localStageDir = "";

    private String senderCode = "SAM001";
    private String receiverCode = "CSDSC";

    /** 自动报盘格式：FIXED_GBK（中登定长 GBK）或 PIPE */
    private String autoFormat = "FIXED_GBK";

    private int connectTimeoutSeconds = 10;
    private String sendCron = "0 30 16 * * ?";
    private String receiveCron = "0 45 17 * * ?";
}
