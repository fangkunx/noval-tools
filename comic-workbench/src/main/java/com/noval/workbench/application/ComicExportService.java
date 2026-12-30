package com.noval.workbench.application;

import com.noval.workbench.domain.model.Novel;
import com.noval.workbench.domain.model.Shot;
import com.noval.workbench.domain.repository.NovelRepository;
import com.noval.workbench.domain.repository.ShotRepository;
import com.noval.workbench.infrastructure.storage.LocalImageStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 漫画批量导出：将小说全部分镜的主图按分镜顺序打包为 ZIP，
 * 图片按 001~00n 连续序号命名（跳过无主图或下载失败的分镜）。
 */
@Service
public class ComicExportService {

    private static final Logger log = LoggerFactory.getLogger(ComicExportService.class);

    private final ShotRepository shotRepository;
    private final NovelRepository novelRepository;
    private final LocalImageStorage localImageStorage;

    public ComicExportService(ShotRepository shotRepository,
                              NovelRepository novelRepository,
                              LocalImageStorage localImageStorage) {
        this.shotRepository = shotRepository;
        this.novelRepository = novelRepository;
        this.localImageStorage = localImageStorage;
    }

    public ComicExportArchive exportComic(Long novelId) {
        if (novelId == null) {
            throw new IllegalArgumentException("缺少小说 ID");
        }
        Novel novel = novelRepository.findById(novelId).orElse(null);
        if (novel == null) {
            throw new IllegalArgumentException("小说不存在: " + novelId);
        }
        List<Shot> shots = shotRepository.findByNovelId(novelId);
        if (shots == null || shots.isEmpty()) {
            throw new IllegalArgumentException("该小说暂无分镜，无法导出漫画");
        }

        int missingCount = 0;
        List<Shot> candidates = new ArrayList<>();
        for (Shot shot : shots) {
            String imageUrl = shot.getMainImageUrl();
            if (imageUrl == null || imageUrl.trim().isEmpty()) {
                missingCount++;
                continue;
            }
            candidates.add(shot);
        }
        if (candidates.isEmpty()) {
            throw new IllegalArgumentException("暂无可导出的漫画图片，请先生成分镜主图");
        }

        Path tempZip = null;
        int exportedCount = 0;
        int failedCount = 0;
        try {
            tempZip = Files.createTempFile("comic-export-", ".zip");
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(tempZip))) {
                for (Shot shot : candidates) {
                    try {
                        LoadedImage image = loadImage(shot.getMainImageUrl().trim());
                        if (image.bytes.length == 0) {
                            throw new IOException("图片内容为空");
                        }
                        exportedCount++;
                        String entryName = String.format(Locale.ROOT, "%03d%s", exportedCount, image.extension);
                        ZipEntry entry = new ZipEntry(entryName);
                        entry.setTime(System.currentTimeMillis());
                        zos.putNextEntry(entry);
                        zos.write(image.bytes);
                        zos.closeEntry();
                    } catch (Exception e) {
                        failedCount++;
                        log.warn("导出漫画跳过图片: novelId={}, shotId={}, sequence={}, url={}, error={}",
                                novelId, shot.getId(), shot.getSequence(), shot.getMainImageUrl(), e.getMessage());
                    }
                }
            }
            if (exportedCount == 0) {
                deleteQuietly(tempZip);
                throw new IllegalStateException("漫画图片全部下载失败，请检查图片地址是否可访问");
            }
            long contentLength = Files.size(tempZip);
            String fileName = buildZipFileName(novel.getTitle(), novelId);
            return new ComicExportArchive(tempZip, fileName, contentLength,
                    exportedCount, missingCount + failedCount);
        } catch (IllegalStateException e) {
            deleteQuietly(tempZip);
            throw e;
        } catch (IOException e) {
            deleteQuietly(tempZip);
            throw new IllegalStateException("生成漫画压缩包失败: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            deleteQuietly(tempZip);
            throw e;
        }
    }

    private String buildZipFileName(String title, Long novelId) {
        String safe = title == null ? "" : title.trim();
        safe = safe.replaceAll("[\\\\/:*?\"<>|\\r\\n]+", "_");
        if (safe.isEmpty()) {
            safe = "novel-" + novelId;
        }
        if (safe.length() > 80) {
            safe = safe.substring(0, 80);
        }
        return safe + "-漫画.zip";
    }

    private LoadedImage loadImage(String imageUrl) throws IOException {
        if (imageUrl.startsWith("/uploads/")) {
            Path file = resolveLocalFile(imageUrl);
            byte[] bytes = Files.readAllBytes(file);
            String extension = resolveExtension(bytes, null, imageUrl);
            return new LoadedImage(bytes, extension);
        }
        if (imageUrl.startsWith("http://") || imageUrl.startsWith("https://")) {
            DownloadedImage downloaded = download(imageUrl);
            String extension = resolveExtension(downloaded.bytes, downloaded.contentType, imageUrl);
            return new LoadedImage(downloaded.bytes, extension);
        }
        throw new IOException("不支持的图片地址: " + imageUrl);
    }

    private Path resolveLocalFile(String url) throws IOException {
        String relative = url.substring("/uploads/".length());
        int query = relative.indexOf('?');
        if (query >= 0) {
            relative = relative.substring(0, query);
        }
        Path root = localImageStorage.getUploadsRoot();
        Path file = root.resolve(relative).normalize();
        if (!file.startsWith(root)) {
            throw new IOException("非法的本地图片路径: " + url);
        }
        if (!Files.isRegularFile(file)) {
            throw new IOException("本地图片不存在: " + url);
        }
        return file;
    }

    private DownloadedImage download(String imageUrl) throws IOException {
        String currentUrl = imageUrl;
        for (int redirect = 0; redirect < 5; redirect++) {
            HttpURLConnection conn = null;
            try {
                URL target = new URL(currentUrl);
                conn = (HttpURLConnection) target.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; NovalWorkbench/1.0)");
                int status = conn.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.trim().isEmpty()) {
                        throw new IOException("重定向缺少 Location");
                    }
                    currentUrl = new URL(target, location.trim()).toString();
                    continue;
                }
                if (status < 200 || status >= 300) {
                    throw new IOException("HTTP " + status);
                }
                try (InputStream in = conn.getInputStream();
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                    return new DownloadedImage(out.toByteArray(), conn.getContentType());
                }
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        throw new IOException("重定向次数过多");
    }

    private String resolveExtension(byte[] bytes, String contentType, String url) {
        if (bytes != null && bytes.length >= 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            if (b0 == 0x89 && b1 == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47) {
                return ".png";
            }
            if (b0 == 0xFF && b1 == 0xD8) {
                return ".jpg";
            }
            if (bytes.length >= 6 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') {
                return ".gif";
            }
            if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                    && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
                return ".webp";
            }
        }
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (ct.contains("jpeg") || ct.contains("jpg")) return ".jpg";
        if (ct.contains("webp")) return ".webp";
        if (ct.contains("gif")) return ".gif";
        String path = url == null ? "" : url;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return ".jpg";
        if (lower.endsWith(".webp")) return ".webp";
        if (lower.endsWith(".gif")) return ".gif";
        return ".png";
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // ignore cleanup failure
        }
    }

    private static class LoadedImage {
        private final byte[] bytes;
        private final String extension;

        private LoadedImage(byte[] bytes, String extension) {
            this.bytes = bytes;
            this.extension = extension;
        }
    }

    private static class DownloadedImage {
        private final byte[] bytes;
        private final String contentType;

        private DownloadedImage(byte[] bytes, String contentType) {
            this.bytes = bytes;
            this.contentType = contentType;
        }
    }
}
