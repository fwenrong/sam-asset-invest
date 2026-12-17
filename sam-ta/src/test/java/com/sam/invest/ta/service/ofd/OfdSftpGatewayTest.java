package com.sam.invest.ta.service.ofd;

import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OfdSftpGatewayTest {

    @TempDir
    Path tempDir;

    @Test
    void sftpUploadDownloadAndArchiveOverRealSshdServer() throws Exception {
        Path sftpRoot = Files.createDirectories(tempDir.resolve("sftp-root"));
        Files.createDirectories(sftpRoot.resolve("upload"));
        Files.createDirectories(sftpRoot.resolve("download"));
        Files.createDirectories(sftpRoot.resolve("archive"));
        byte[] dlBytes = "OFDCFDAT\nOFDCFEND\n".getBytes(StandardCharsets.UTF_8);
        Files.write(sftpRoot.resolve("download/OFD_CSDSC_SAM001_20261216_05.txt"), dlBytes);

        SshServer sshd = SshServer.setUpDefaultServer();
        sshd.setHost("127.0.0.1");
        sshd.setPort(0);
        sshd.setKeyPairProvider(new SimpleGeneratorHostKeyProvider(tempDir.resolve("hostkey.ser")));
        sshd.setPasswordAuthenticator((username, password, session) ->
                "ta_user".equals(username) && "ta_pass".equals(password));
        sshd.setSubsystemFactories(List.of(new SftpSubsystemFactory()));
        sshd.setFileSystemFactory(new VirtualFileSystemFactory(sftpRoot));
        sshd.start();

        try {
            OfdSftpProperties props = new OfdSftpProperties();
            props.setEnabled(true);
            props.setMode("SFTP");
            props.setHost("127.0.0.1");
            props.setPort(sshd.getPort());
            props.setUsername("ta_user");
            props.setPassword("ta_pass");
            props.setRemoteUploadDir("/upload");
            props.setRemoteDownloadDir("/download");
            props.setRemoteArchiveDir("/archive");

            OfdSftpGateway gateway = new OfdSftpGateway(props);
            byte[] upBytes = "UPLOAD_TEST".getBytes(StandardCharsets.UTF_8);
            gateway.uploadFiles(Map.of("OFD_SAM001_CSDSC_20261216_01.txt", upBytes));
            assertArrayEquals(upBytes, Files.readAllBytes(sftpRoot.resolve("upload/OFD_SAM001_CSDSC_20261216_01.txt")));

            List<String> pending = gateway.listDownloadFileNames();
            assertEquals(List.of("OFD_CSDSC_SAM001_20261216_05.txt"), pending);

            Map<String, byte[]> downloaded = gateway.downloadAll();
            assertArrayEquals(dlBytes, downloaded.get("OFD_CSDSC_SAM001_20261216_05.txt"));

            gateway.archiveDownloadFiles(pending);
            assertFalse(Files.exists(sftpRoot.resolve("download/OFD_CSDSC_SAM001_20261216_05.txt")));
            assertTrue(Files.exists(sftpRoot.resolve("archive/OFD_CSDSC_SAM001_20261216_05.txt")));
        } finally {
            sshd.stop(true);
        }
    }
}
