package com.noval.workbench.application;

import java.nio.file.Path;

/**
 * 漫画导出结果：临时 ZIP 文件及导出统计。
 * 调用方负责在响应输出完成后删除临时文件。
 */
public class ComicExportArchive {

    private final Path zipPath;
    private final String fileName;
    private final long contentLength;
    private final int exportedCount;
    private final int skippedCount;

    public ComicExportArchive(Path zipPath, String fileName, long contentLength,
                              int exportedCount, int skippedCount) {
        this.zipPath = zipPath;
        this.fileName = fileName;
        this.contentLength = contentLength;
        this.exportedCount = exportedCount;
        this.skippedCount = skippedCount;
    }

    public Path getZipPath() { return zipPath; }
    public String getFileName() { return fileName; }
    public long getContentLength() { return contentLength; }
    public int getExportedCount() { return exportedCount; }
    public int getSkippedCount() { return skippedCount; }
}
