package com.noval.workbench.infrastructure.repository;

import com.noval.workbench.domain.model.ComicSetting;
import com.noval.workbench.domain.repository.ComicSettingRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

@Repository
public class JdbcComicSettingRepository implements ComicSettingRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcComicSettingRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<ComicSetting> findByNovelId(Long novelId) {
        if (novelId == null) {
            return Optional.empty();
        }
        // 同一本小说若存在历史重复配置，优先取最新一条
        List<ComicSetting> results = jdbcTemplate.query(
                "SELECT * FROM comic_setting WHERE novel_id = ? ORDER BY id DESC LIMIT 1",
                new RowMapper<ComicSetting>() {
                    @Override
                    public ComicSetting mapRow(ResultSet rs, int rowNum) throws SQLException {
                        return new ComicSetting.Builder()
                                .id(rs.getLong("id"))
                                .novelId(rs.getLong("novel_id"))
                                .textModelId(normalizeModelId(rs.getString("text_model_id")))
                                .imageModelId(normalizeModelId(rs.getString("image_model_id")))
                                .artStyleId(rs.getString("art_style_id"))
                                .prefixPrompt(rs.getString("prefix_prompt"))
                                .suffixPrompt(rs.getString("suffix_prompt"))
                                .aspectRatio(rs.getString("aspect_ratio"))
                                .inferencePromptTemplateId(readNullableLong(rs, "inference_prompt_template_id"))
                                .build();
                    }
                }, novelId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    /**
     * 兼容历史数据：旧版本在 comic_setting 中保存的是账号表 id（纯数字），
     * 这类值不是 gateway 模型 ID，读取时统一视为未配置，让用户在漫画设置中重新选择。
     */
    private String normalizeModelId(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        boolean legacyNumericId = true;
        for (int i = 0; i < trimmed.length(); i++) {
            if (!Character.isDigit(trimmed.charAt(i))) {
                legacyNumericId = false;
                break;
            }
        }
        return legacyNumericId ? null : trimmed;
    }

    @Override
    public ComicSetting save(ComicSetting setting) {
        if (setting.getId() == null) {
            jdbcTemplate.update(
                    "INSERT INTO comic_setting (novel_id, text_model_id, image_model_id, art_style_id, prefix_prompt, suffix_prompt, aspect_ratio, inference_prompt_template_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    setting.getNovelId(), setting.getTextModelId(), setting.getImageModelId(),
                    setting.getArtStyleId(), setting.getPrefixPrompt(), setting.getSuffixPrompt(),
                    setting.getAspectRatio(), setting.getInferencePromptTemplateId());
            return findByNovelId(setting.getNovelId()).orElse(setting);
        } else {
            jdbcTemplate.update(
                    "UPDATE comic_setting SET text_model_id=?, image_model_id=?, art_style_id=?, prefix_prompt=?, suffix_prompt=?, aspect_ratio=?, inference_prompt_template_id=? WHERE id=?",
                    setting.getTextModelId(), setting.getImageModelId(),
                    setting.getArtStyleId(), setting.getPrefixPrompt(), setting.getSuffixPrompt(),
                    setting.getAspectRatio(), setting.getInferencePromptTemplateId(), setting.getId());
            return findByNovelId(setting.getNovelId()).orElse(setting);
        }
    }

    private Long readNullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : Long.valueOf(value);
    }
}
