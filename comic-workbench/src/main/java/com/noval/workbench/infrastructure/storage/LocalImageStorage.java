package com.noval.workbench.infrastructure.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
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
}
