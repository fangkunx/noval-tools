package com.noval.workbench.infrastructure.storage;

import com.noval.gateway.infrastructure.config.QiniuConfig;
import com.noval.gateway.infrastructure.storage.QiniuStorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 云盘图片存储（默认七牛云）：将本地 /uploads 图片或远程图片上传到七牛云，
 * 返回可公网访问的云盘 URL。
 */
@Component
public class CloudImageStorage {

    private static final Logger log = LoggerFactory.getLogger(CloudImageStorage.class);

    private final LocalImageStorage localImageStorage;
    private final QiniuStorageService qiniuStorageService;
    private final QiniuConfig qiniuConfig;

    public CloudImageStorage(LocalImageStorage localImageStorage,
                             QiniuStorageService qiniuStorageService,
                             QiniuConfig qiniuConfig) {
        this.localImageStorage = localImageStorage;
        this.qiniuStorageService = qiniuStorageService;
        this.qiniuConfig = qiniuConfig;
    }

    public boolean isConfigured() {
        return qiniuConfig != null && qiniuConfig.isConfigured();
    }

    public boolean isCloudUrl(String imageUrl) {
        if (imageUrl == null || imageUrl.trim().isEmpty() || qiniuConfig == null) {
            return false;
        }
        String domain = normalizeDomain(qiniuConfig.getDomain());
        return !domain.isEmpty() && imageUrl.trim().startsWith(domain);
    }

    /**
     * 将图片地址对应的内容上传到云盘，返回云盘 URL。
     * 若图片已经在云盘域名下，直接返回原地址。
     */
    public String upload(String imageUrl) {
        if (imageUrl == null || imageUrl.trim().isEmpty()) {
            throw new IllegalArgumentException("图片地址为空");
        }
        String url = imageUrl.trim();
        if (isCloudUrl(url)) {
            return url;
        }
        if (!isConfigured()) {
            throw new IllegalStateException("七牛云未配置，请设置 gateway.qiniu.access-key / secret-key / bucket / domain");
        }

        byte[] bytes;
        String contentType;
        String filename;
        if (url.startsWith("/uploads/")) {
            Path file = resolveLocalFile(url);
            try {
                bytes = Files.readAllBytes(file);
            } catch (IOException e) {
                throw new IllegalStateException("读取本地图片失败: " + url + " (" + e.getMessage() + ")", e);
            }
            filename = file.getFileName().toString();
            contentType = guessContentType(filename);
        } else if (url.startsWith("http://") || url.startsWith("https://")) {
            DownloadedImage downloaded = download(url);
            bytes = downloaded.bytes;
            contentType = downloaded.contentType;
            filename = downloaded.filename;
        } else {
            throw new IllegalArgumentException("不支持的图片地址: " + url);
        }

        if (bytes.length == 0) {
            throw new IllegalStateException("图片内容为空: " + url);
        }
        String cloudUrl = qiniuStorageService.uploadBytes(bytes, contentType, filename);
        log.info("图片已上传云盘: {} -> {}", url, cloudUrl);
        return cloudUrl;
    }

    private Path resolveLocalFile(String url) {
        String relative = url.substring("/uploads/".length());
        int query = relative.indexOf('?');
        if (query >= 0) {
            relative = relative.substring(0, query);
        }
        Path root = localImageStorage.getUploadsRoot();
        Path file = root.resolve(relative).normalize();
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException("非法的本地图片路径: " + url);
        }
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException("本地图片不存在: " + url);
        }
        return file;
    }

    private DownloadedImage download(String url) {
        HttpURLConnection conn = null;
        try {
            URL target = new URL(url);
            conn = (HttpURLConnection) target.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setInstanceFollowRedirects(true);
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("下载图片失败: HTTP " + status + " " + url);
            }
            byte[] bytes;
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                bytes = out.toByteArray();
            }
            String contentType = conn.getContentType();
            String filename = extractFilename(target.getPath());
            return new DownloadedImage(bytes, contentType, filename);
        } catch (IOException e) {
            throw new IllegalStateException("下载图片失败: " + url + " (" + e.getMessage() + ")", e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private String extractFilename(String path) {
        if (path == null) {
            return "";
        }
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private String guessContentType(String filename) {
        String lower = filename == null ? "" : filename.toLowerCase();
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        return "image/png";
    }

    private String normalizeDomain(String domain) {
        if (domain == null) {
            return "";
        }
        String value = domain.trim();
        if (value.isEmpty()) {
            return "";
        }
        if (!value.endsWith("/")) {
            value = value + "/";
        }
        return value;
    }

    private static class DownloadedImage {
        private final byte[] bytes;
        private final String contentType;
        private final String filename;

        private DownloadedImage(byte[] bytes, String contentType, String filename) {
            this.bytes = bytes;
            this.contentType = contentType;
            this.filename = filename;
        }
    }
}
