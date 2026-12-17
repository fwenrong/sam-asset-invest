package com.sam.invest.ta.service.ofd;

import com.sam.invest.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.keyverifier.AcceptAllServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.KeyPair;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 中登 / 外接 TA SFTP 与前置机共享目录传输客户端。
 *
 * <p>支持 {@code SFTP}（基于 Apache MINA SSHD 客户端，支持密码与 SSH 私钥认证）
 * 与 {@code LOCAL_DIR}（前置机挂载共享目录）两种工作模式。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OfdSftpGateway {

    private final OfdSftpProperties properties;

    public record RemoteFile(String fileName, byte[] content) {
    }

    public boolean isLocalDirMode() {
        return "LOCAL_DIR".equalsIgnoreCase(properties.getMode());
    }

    public String channelModeTag() {
        return isLocalDirMode() ? "LOCAL_DIR" : "SFTP";
    }

    public void uploadFiles(Map<String, byte[]> files) {
        if (files == null || files.isEmpty()) {
            return;
        }
        if (isLocalDirMode()) {
            uploadToLocalDir(files);
            return;
        }
        withSftp(sftp -> {
            String dir = normalizeRemoteDir(properties.getRemoteUploadDir());
            ensureRemoteDir(sftp, dir);
            for (Map.Entry<String, byte[]> entry : files.entrySet()) {
                String remotePath = joinRemote(dir, entry.getKey());
                try (OutputStream os = sftp.write(remotePath,
                        SftpClient.OpenMode.Create, SftpClient.OpenMode.Truncate, SftpClient.OpenMode.Write)) {
                    os.write(entry.getValue());
                }
            }
            return null;
        });
    }

    public List<String> listDownloadFileNames() {
        if (isLocalDirMode()) {
            Path dir = resolveLocalSubDir("download", properties.getRemoteDownloadDir());
            if (!Files.exists(dir)) {
                return List.of();
            }
            List<String> names = new ArrayList<>();
            try (var stream = Files.list(dir)) {
                stream.filter(Files::isRegularFile)
                        .map(p -> p.getFileName().toString())
                        .sorted()
                        .forEach(names::add);
            } catch (IOException ex) {
                throw new ServiceException(500, "读取前置机下载目录失败：" + ex.getMessage());
            }
            return names;
        }
        return withSftp(sftp -> {
            String dir = normalizeRemoteDir(properties.getRemoteDownloadDir());
            ensureRemoteDir(sftp, dir);
            List<String> names = new ArrayList<>();
            for (SftpClient.DirEntry entry : sftp.readDir(dir)) {
                String name = entry.getFilename();
                if (".".equals(name) || "..".equals(name)) {
                    continue;
                }
                if (entry.getAttributes() == null || entry.getAttributes().isRegularFile()) {
                    names.add(name);
                }
            }
            names.sort(String::compareTo);
            return names;
        });
    }

    public Map<String, byte[]> downloadAll() {
        if (isLocalDirMode()) {
            Path dir = resolveLocalSubDir("download", properties.getRemoteDownloadDir());
            if (!Files.exists(dir)) {
                return Map.of();
            }
            Map<String, byte[]> out = new LinkedHashMap<>();
            try (var stream = Files.list(dir)) {
                List<Path> files = stream.filter(Files::isRegularFile).sorted().toList();
                for (Path p : files) {
                    out.put(p.getFileName().toString(), Files.readAllBytes(p));
                }
            } catch (IOException ex) {
                throw new ServiceException(500, "读取前置机下载目录文件失败：" + ex.getMessage());
            }
            return out;
        }
        return withSftp(sftp -> {
            String dir = normalizeRemoteDir(properties.getRemoteDownloadDir());
            ensureRemoteDir(sftp, dir);
            List<String> names = new ArrayList<>();
            for (SftpClient.DirEntry entry : sftp.readDir(dir)) {
                String name = entry.getFilename();
                if (".".equals(name) || "..".equals(name)) {
                    continue;
                }
                if (entry.getAttributes() == null || entry.getAttributes().isRegularFile()) {
                    names.add(name);
                }
            }
            names.sort(String::compareTo);
            Map<String, byte[]> out = new LinkedHashMap<>();
            for (String name : names) {
                String remotePath = joinRemote(dir, name);
                try (InputStream is = sftp.read(remotePath)) {
                    out.put(name, readAll(is));
                }
            }
            return out;
        });
    }

    public void archiveDownloadFiles(List<String> fileNames) {
        if (fileNames == null || fileNames.isEmpty()) {
            return;
        }
        if (isLocalDirMode()) {
            Path downloadDir = resolveLocalSubDir("download", properties.getRemoteDownloadDir());
            Path archiveDir = resolveLocalSubDir("archive", properties.getRemoteArchiveDir());
            try {
                Files.createDirectories(archiveDir);
                for (String name : fileNames) {
                    Path src = downloadDir.resolve(name);
                    if (Files.exists(src)) {
                        Files.move(src, archiveDir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            } catch (IOException ex) {
                throw new ServiceException(500, "归档前置机文件失败：" + ex.getMessage());
            }
            return;
        }
        withSftp(sftp -> {
            String downloadDir = normalizeRemoteDir(properties.getRemoteDownloadDir());
            String archiveDir = normalizeRemoteDir(properties.getRemoteArchiveDir());
            ensureRemoteDir(sftp, archiveDir);
            for (String name : fileNames) {
                String src = joinRemote(downloadDir, name);
                String dst = joinRemote(archiveDir, name);
                try {
                    sftp.remove(dst);
                } catch (Exception ignored) {
                }
                sftp.rename(src, dst);
            }
            return null;
        });
    }

    private void uploadToLocalDir(Map<String, byte[]> files) {
        Path dir = resolveLocalSubDir("upload", properties.getRemoteUploadDir());
        try {
            Files.createDirectories(dir);
            for (Map.Entry<String, byte[]> entry : files.entrySet()) {
                Files.write(dir.resolve(entry.getKey()), entry.getValue());
            }
        } catch (IOException ex) {
            throw new ServiceException(500, "写入前置机发送目录失败：" + ex.getMessage());
        }
    }

    private Path resolveLocalSubDir(String subName, String fallback) {
        if (StringUtils.hasText(properties.getLocalStageDir())) {
            return Paths.get(properties.getLocalStageDir().trim(), subName);
        }
        if (StringUtils.hasText(fallback)) {
            return Paths.get(fallback.trim());
        }
        throw new ServiceException(400, "尚未配置前置机共享目录（sam.ta.sftp.local-stage-dir）");
    }

    @FunctionalInterface
    private interface SftpWork<T> {
        T apply(SftpClient sftp) throws Exception;
    }

    private <T> T withSftp(SftpWork<T> work) {
        if (!StringUtils.hasText(properties.getHost()) || !StringUtils.hasText(properties.getUsername())) {
            throw new ServiceException(400, "尚未配置 SFTP 主机或用户名（sam.ta.sftp.host / username）");
        }
        long timeoutSec = Math.max(3, properties.getConnectTimeoutSeconds());
        try (SshClient client = SshClient.setUpDefaultClient()) {
            client.setServerKeyVerifier(AcceptAllServerKeyVerifier.INSTANCE);
            client.start();
            try (ClientSession session = client.connect(
                            properties.getUsername().trim(),
                            properties.getHost().trim(),
                            properties.getPort())
                    .verify(Duration.ofSeconds(timeoutSec))
                    .getSession()) {
                if (StringUtils.hasText(properties.getPrivateKeyPath())) {
                    Path keyPath = Paths.get(properties.getPrivateKeyPath().trim());
                    Iterable<KeyPair> keys = SecurityUtils.loadKeyPairIdentities(
                            session, org.apache.sshd.common.NamedResource.ofName(keyPath.toString()),
                            Files.newInputStream(keyPath), null);
                    if (keys != null) {
                        for (KeyPair kp : keys) {
                            session.addPublicKeyIdentity(kp);
                        }
                    }
                }
                if (StringUtils.hasText(properties.getPassword())) {
                    session.addPasswordIdentity(properties.getPassword());
                }
                session.auth().verify(Duration.ofSeconds(timeoutSec));
                try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(session)) {
                    return work.apply(sftp);
                }
            }
        } catch (ServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("[ofdSftp] SFTP 操作失败 host={}:{} error={}",
                    properties.getHost(), properties.getPort(), ex.getMessage());
            throw new ServiceException(502, "SFTP 通道操作失败：" + ex.getMessage());
        }
    }

    private static void ensureRemoteDir(SftpClient sftp, String dir) throws IOException {
        if (!StringUtils.hasText(dir) || "/".equals(dir)) {
            return;
        }
        String[] parts = dir.split("/");
        StringBuilder current = new StringBuilder();
        boolean abs = dir.startsWith("/");
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (abs || current.length() > 0) {
                current.append('/');
            }
            current.append(part);
            String candidate = current.toString();
            try {
                sftp.stat(candidate);
            } catch (IOException notFound) {
                try {
                    sftp.mkdir(candidate);
                } catch (IOException ignoreExists) {
                }
            }
        }
    }

    private static String normalizeRemoteDir(String dir) {
        if (!StringUtils.hasText(dir)) {
            return "/";
        }
        String trimmed = dir.trim().replace('\\', '/');
        if (trimmed.length() > 1 && trimmed.endsWith("/")) {
            return trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String joinRemote(String dir, String name) {
        return "/".equals(dir) ? "/" + name : dir + "/" + name;
    }

    private static byte[] readAll(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        is.transferTo(bos);
        return bos.toByteArray();
    }
}
