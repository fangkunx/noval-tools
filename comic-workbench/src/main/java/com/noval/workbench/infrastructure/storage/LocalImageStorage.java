package com.noval.workbench.infrastructure.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;
import java.util.UUID;

/**
 * 本地图片存储：将 gateway 返回的 base64 图片写入 ./uploads/generated/，
 * 通过 /uploads/** 静态资源访问。
 */
@Component
public class LocalImageStorage {

    private static final Logger log = LoggerFactory.getLogger(LocalImageStorage.class);

    private static final int MAX_IMAGE_BYTES = 30 * 1024 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 60000;
    private static final int DOWNLOAD_RETRIES = 2;

    private final Path uploadsRoot;

    public LocalImageStorage(@Value("${workbench.uploads-dir:./uploads}") String uploadsDir) {
        this.uploadsRoot = Paths.get(uploadsDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.uploadsRoot);
        } catch (IOException e) {
            log.warn("创建上传目录失败: {}", this.uploadsRoot, e);
        }
    }

    public Path getUploadsRoot() {
        return uploadsRoot;
    }

    /**
     * 保存 base64 图片为 png 文件，返回可访问的 /uploads/... URL。
     */
    public String saveBase64Png(String base64Data) {
        if (base64Data == null || base64Data.trim().isEmpty()) {
            throw new IllegalArgumentException("图片 base64 数据为空");
        }
        String content = base64Data.trim();
        if (content.startsWith("data:")) {
            int comma = content.indexOf(',');
            if (comma >= 0) {
                content = content.substring(comma + 1);
            }
        }
        byte[] bytes;
        try {
            bytes = Base64.getMimeDecoder().decode(content);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("图片 base64 解码失败: " + e.getMessage(), e);
        }
        if (bytes.length == 0) {
            throw new IllegalStateException("图片 base64 解码结果为空");
        }

        String filename = UUID.randomUUID().toString().replace("-", "") + ".png";
        Path generatedDir = uploadsRoot.resolve("generated");
        try {
            Files.createDirectories(generatedDir);
            Files.write(generatedDir.resolve(filename), bytes);
        } catch (IOException e) {
            throw new IllegalStateException("图片保存到本地失败: " + e.getMessage(), e);
        }
        return "/uploads/generated/" + filename;
    }

    /**
     * 保存前端上传的图片（画风图片等）到 uploads/styles 目录，返回本地可访问 URL。
     * 仅接受 png/jpg/webp/gif，按文件魔数或 Content-Type/扩展名校验。
     */
    public String saveUploadedImage(byte[] bytes, String originalFilename, String contentType) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("图片内容为空");
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("图片超过大小上限(30MB)");
        }
        String extension = detectExtensionByMagic(bytes);
        if (extension == null) {
            extension = detectExtensionByContentType(contentType);
        }
        if (extension == null) {
            extension = detectExtensionByFilename(originalFilename);
        }
        if (extension == null) {
            throw new IllegalArgumentException("仅支持 png/jpg/webp/gif 图片");
        }
        String filename = UUID.randomUUID().toString().replace("-", "") + "." + extension;
        Path stylesDir = uploadsRoot.resolve("styles");
        try {
            Files.createDirectories(stylesDir);
            Files.write(stylesDir.resolve(filename), bytes);
        } catch (IOException e) {
            throw new IllegalStateException("图片保存到本地失败: " + e.getMessage(), e);
        }
        return "/uploads/styles/" + filename;
    }

    private String detectExtensionByFilename(String filename) {
        if (filename == null) {
            return null;
        }
        String lower = filename.trim().toLowerCase();
        int dot = lower.lastIndexOf('.');
        if (dot < 0) {
            return null;
        }
        String ext = lower.substring(dot + 1);
        if ("png".equals(ext)) return "png";
        if ("jpg".equals(ext) || "jpeg".equals(ext)) return "jpg";
        if ("webp".equals(ext)) return "webp";
        if ("gif".equals(ext)) return "gif";
        return null;
    }

    /**
     * 将远程 http(s) 图片下载并保存到本地 uploads/generated 目录，返回本地可访问 URL。
     * 失败会重试 2 次（间隔 1 秒），每次重试前校验响应：仅接受图片内容且不超过 30MB。
     */
    public String saveRemoteImage(String imageUrl) {
        if (imageUrl == null || imageUrl.trim().isEmpty()) {
            throw new IllegalArgumentException("图片地址为空");
        }
        String url = imageUrl.trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new IllegalArgumentException("仅支持 http/https 图片地址: " + url);
        }

        Exception lastError = null;
        for (int attempt = 0; attempt <= DOWNLOAD_RETRIES; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            try {
                RemoteImage image = downloadRemoteImage(url);
                return writeGeneratedImage(image.bytes, image.extension);
            } catch (Exception e) {
                lastError = e;
                log.warn("远程图片下载失败(第{}次): url={}, error={}", attempt + 1, url, e.getMessage());
            }
        }
        throw new IllegalStateException("远程图片下载失败: " + url
                + (lastError != null && lastError.getMessage() != null ? " (" + lastError.getMessage() + ")" : ""),
                lastError);
    }

    private RemoteImage downloadRemoteImage(String url) throws IOException {
        HttpURLConnection conn = null;
        try {
            URL target = new URL(url);
            conn = (HttpURLConnection) target.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; WorkbenchImageBackup/1.0)");
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("下载图片失败: HTTP " + status);
            }
            long contentLength = conn.getContentLengthLong();
            if (contentLength > MAX_IMAGE_BYTES) {
                throw new IllegalStateException("图片超过大小上限(30MB): " + contentLength + " bytes");
            }
            byte[] bytes;
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                long total = 0;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_IMAGE_BYTES) {
                        throw new IllegalStateException("图片超过大小上限(30MB)");
                    }
                    out.write(buffer, 0, read);
                }
                bytes = out.toByteArray();
            }
            if (bytes.length == 0) {
                throw new IllegalStateException("下载的图片内容为空");
            }
            String extension = detectExtensionByMagic(bytes);
            if (extension == null) {
                extension = detectExtensionByContentType(conn.getContentType());
            }
            if (extension == null) {
                throw new IllegalStateException("响应内容不是受支持的图片格式(png/jpg/webp/gif)");
            }
            return new RemoteImage(bytes, extension);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private String writeGeneratedImage(byte[] bytes, String extension) {
        String filename = UUID.randomUUID().toString().replace("-", "") + "." + extension;
        Path generatedDir = uploadsRoot.resolve("generated");
        try {
            Files.createDirectories(generatedDir);
            Files.write(generatedDir.resolve(filename), bytes);
        } catch (IOException e) {
            throw new IllegalStateException("图片保存到本地失败: " + e.getMessage(), e);
        }
        return "/uploads/generated/" + filename;
    }

    private String detectExtensionByMagic(byte[] bytes) {
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89 && (bytes[1] & 0xFF) == 0x50
                && (bytes[2] & 0xFF) == 0x4E && (bytes[3] & 0xFF) == 0x47
                && (bytes[4] & 0xFF) == 0x0D && (bytes[5] & 0xFF) == 0x0A
                && (bytes[6] & 0xFF) == 0x1A && (bytes[7] & 0xFF) == 0x0A) {
            return "png";
        }
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "jpg";
        }
        if (bytes.length >= 6
                && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F'
                && bytes[3] == '8' && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a') {
            return "gif";
        }
        if (bytes.length >= 12
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "webp";
        }
        return null;
    }

    private String detectExtensionByContentType(String contentType) {
        if (contentType == null) {
            return null;
        }
        String type = contentType.trim().toLowerCase();
        int semicolon = type.indexOf(';');
        if (semicolon >= 0) {
            type = type.substring(0, semicolon).trim();
        }
        if ("image/png".equals(type)) return "png";
        if ("image/jpeg".equals(type) || "image/jpg".equals(type)) return "jpg";
        if ("image/webp".equals(type)) return "webp";
        if ("image/gif".equals(type)) return "gif";
        return null;
    }

    private static class RemoteImage {
        private final byte[] bytes;
        private final String extension;

        private RemoteImage(byte[] bytes, String extension) {
            this.bytes = bytes;
            this.extension = extension;
        }
    }
}
