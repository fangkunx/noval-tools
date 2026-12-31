package com.noval.workbench.infrastructure.persistence;

import com.noval.workbench.domain.model.ShotState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * SQLite 数据库初始化器
 */
@Component
public class DatabaseInitializer {

    private static final Logger log = LoggerFactory.getLogger(DatabaseInitializer.class);
    private final DataSource dataSource;

    public DatabaseInitializer(@Qualifier("dataSource") DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @PostConstruct
    public void init() throws SQLException {
        // 清理残留的 SQLite native DLL 文件，防止启动时文件被锁
        cleanStaleSqliteDlls();

        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {

            stmt.execute("CREATE TABLE IF NOT EXISTS account (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "name TEXT NOT NULL, " +
                    "protocol TEXT, " +
                    "api_url TEXT, " +
                    "api_key TEXT, " +
                    "model_id TEXT, " +
                    "display_name TEXT, " +
                    "capabilities TEXT, " +
                    "enabled INTEGER DEFAULT 1, " +
                    "vip INTEGER DEFAULT 0)");

            stmt.execute("CREATE TABLE IF NOT EXISTS prompt (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "title TEXT NOT NULL, " +
                    "category TEXT, " +
                    "content TEXT)");

            stmt.execute("CREATE TABLE IF NOT EXISTS art_style (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "name TEXT NOT NULL, " +
                    "description TEXT, " +
                    "scene_description TEXT, " +
                    "image_url TEXT, " +
                    "usage_count INTEGER DEFAULT 0)");

            stmt.execute("CREATE TABLE IF NOT EXISTS novel (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "title TEXT NOT NULL, " +
                    "content TEXT, " +
                    "source TEXT, " +
                    "vip INTEGER DEFAULT 0, " +
                    "status TEXT)");

            stmt.execute("CREATE TABLE IF NOT EXISTS shot (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "novel_id INTEGER, " +
                    "sequence INTEGER, " +
                    "original_text TEXT, " +
                    "scene_description TEXT, " +
                    "prompt_text TEXT, " +
                    "image_urls TEXT, " +
                    "tags TEXT, " +
                    "preset_highlights TEXT, " +
                    "preset_highlights_manual INTEGER DEFAULT 0, " +
                    "state TEXT DEFAULT 'PENDING', " +
                    "main_image_url TEXT, " +
                    "alt_image_urls TEXT, " +
                    "error_message TEXT)");

            stmt.execute("CREATE TABLE IF NOT EXISTS asset (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "novel_id INTEGER, " +
                    "name TEXT NOT NULL, " +
                    "type TEXT, " +
                    "style TEXT, " +
                    "description TEXT, " +
                    "image_url TEXT)");

            stmt.execute("CREATE TABLE IF NOT EXISTS preset (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "novel_id INTEGER, " +
                    "plot_summary TEXT, " +
                    "plot_prompt_template TEXT, " +
                    "character_prompt_template TEXT, " +
                    "scene_prompt_template TEXT, " +
                    "prop_prompt_template TEXT, " +
                    "characters TEXT, " +
                    "scenes TEXT, " +
                    "props TEXT)");

            stmt.execute("CREATE TABLE IF NOT EXISTS comic_setting (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "novel_id INTEGER, " +
                    "text_model_id TEXT, " +
                    "image_model_id TEXT, " +
                    "art_style_id TEXT, " +
                    "prefix_prompt TEXT, " +
                    "suffix_prompt TEXT, " +
                    "aspect_ratio TEXT, " +
                    "inference_prompt_template_id INTEGER)");

            // 兼容旧表：添加新列（如果不存在）
            addColumnIfNotExists(conn, "shot", "main_image_url", "TEXT");
            addColumnIfNotExists(conn, "shot", "alt_image_urls", "TEXT");
            addColumnIfNotExists(conn, "shot", "error_message", "TEXT");
            addColumnIfNotExists(conn, "shot", "preset_highlights", "TEXT");
            addColumnIfNotExists(conn, "shot", "preset_highlights_manual", "INTEGER DEFAULT 0");
            addColumnIfNotExists(conn, "preset", "plot_prompt_template", "TEXT");
            addColumnIfNotExists(conn, "preset", "character_prompt_template", "TEXT");
            addColumnIfNotExists(conn, "preset", "scene_prompt_template", "TEXT");
            addColumnIfNotExists(conn, "preset", "prop_prompt_template", "TEXT");
            addColumnIfNotExists(conn, "comic_setting", "inference_prompt_template_id", "INTEGER");
            addColumnIfNotExists(conn, "art_style", "scene_description", "TEXT");

            // 迁移提示词分类：从中文标签转换为枚举 name
            migratePromptCategories(conn);

            // 启动恢复：上次运行残留的进行中任务统一标记为失败，允许重新提交
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE shot SET state = ?, error_message = ? WHERE state IN (?, ?)")) {
                ps.setString(1, ShotState.FAILED.name());
                ps.setString(2, "服务重启，任务中断");
                ps.setString(3, ShotState.INFERRING.name());
                ps.setString(4, ShotState.GENERATING.name());
                int count = ps.executeUpdate();
                if (count > 0) {
                    log.info("已将 {} 个中断的分镜任务标记为失败", count);
                }
            }
        }
    }

    private void addColumnIfNotExists(Connection conn, String table, String column, String type) {
        try (Statement stmt = conn.createStatement()) {
            ResultSet rs = stmt.executeQuery("PRAGMA table_info(" + table + ")");
            boolean exists = false;
            while (rs.next()) {
                if (column.equals(rs.getString("name"))) {
                    exists = true;
                    break;
                }
            }
            rs.close();
            if (!exists) {
                stmt.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + type);
                log.info("已添加列 {}.{}", table, column);
            }
        } catch (SQLException e) {
            log.warn("添加列 {}.{} 失败: {}", table, column, e.getMessage());
        }
    }

    /**
     * 清理 Temp 目录下残留的 sqlite-jdbc DLL 文件，避免启动时文件被锁
     */
    private void cleanStaleSqliteDlls() {
        String tempDir = System.getProperty("java.io.tmpdir");
        if (tempDir == null) return;
        java.io.File dir = new java.io.File(tempDir);
        java.io.File[] files = dir.listFiles((d, name) -> name.startsWith("sqlite-") && name.endsWith(".dll"));
        if (files == null) return;
        for (java.io.File f : files) {
            try {
                if (f.delete()) {
                    log.info("已清理残留 SQLite DLL: {}", f.getName());
                }
            } catch (Exception e) {
                // 忽略无法删除的文件
            }
        }
    }

    /**
     * 迁移提示词分类：从中文标签转换为枚举 name
     */
    private void migratePromptCategories(Connection conn) {
        // 中文标签到枚举 name 的映射
        String[][] mappings = {
                {"推理模板", "INFERENCE_TEMPLATE"},
                {"智能角色", "SMART_CHARACTER"},
                {"智能场景", "SMART_SCENE"},
                {"智能道具", "SMART_PROP"},
                {"角色设定", "CHARACTER_SETTING"},
                {"场景描述", "SCENE_DESCRIPTION"},
                {"情节发展", "PLOT_DEVELOPMENT"},
                {"对话生成", "DIALOGUE_GENERATION"},
                {"画风描述", "ART_STYLE_DESCRIPTION"},
                {"前后缀", "PREFIX_SUFFIX"},
                {"预设生图后缀", "PRESET_IMAGE_SUFFIX"},
                {"场景生图后缀", "PRESET_SCENE_SUFFIX"},
                {"道具生图后缀", "PRESET_PROP_SUFFIX"},
                {"爆款开头", "POPULAR_OPENING"},
                {"其他", "OTHER"}
        };

        int totalMigrated = 0;
        for (String[] mapping : mappings) {
            String label = mapping[0];
            String name = mapping[1];
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE prompt SET category = ? WHERE category = ?")) {
                ps.setString(1, name);
                ps.setString(2, label);
                int count = ps.executeUpdate();
                if (count > 0) {
                    log.info("已迁移 {} 条提示词分类: {} -> {}", count, label, name);
                    totalMigrated += count;
                }
            } catch (SQLException e) {
                log.warn("迁移提示词分类 {} -> {} 失败: {}", label, name, e.getMessage());
            }
        }

        // 将未匹配的分类转换为 OTHER
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE prompt SET category = ? WHERE category NOT IN (" +
                        "'INFERENCE_TEMPLATE','SMART_CHARACTER','SMART_SCENE','SMART_PROP'," +
                        "'CHARACTER_SETTING','SCENE_DESCRIPTION','PLOT_DEVELOPMENT','DIALOGUE_GENERATION'," +
                        "'ART_STYLE_DESCRIPTION','PREFIX_SUFFIX','PRESET_IMAGE_SUFFIX','PRESET_SCENE_SUFFIX','PRESET_PROP_SUFFIX','POPULAR_OPENING','OTHER')")) {
            ps.setString(1, "OTHER");
            int count = ps.executeUpdate();
            if (count > 0) {
                log.info("已迁移 {} 条未分类提示词 -> OTHER", count);
                totalMigrated += count;
            }
        } catch (SQLException e) {
            log.warn("迁移未分类提示词失败: {}", e.getMessage());
        }

        if (totalMigrated > 0) {
            log.info("提示词分类迁移完成，共迁移 {} 条", totalMigrated);
        }
    }
}
