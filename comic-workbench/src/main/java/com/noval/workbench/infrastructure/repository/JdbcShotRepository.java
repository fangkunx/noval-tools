package com.noval.workbench.infrastructure.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.noval.workbench.domain.model.PresetHighlight;
import com.noval.workbench.domain.model.PresetType;
import com.noval.workbench.domain.model.Shot;
import com.noval.workbench.domain.model.ShotState;
import com.noval.workbench.domain.repository.ShotRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Repository
public class JdbcShotRepository implements ShotRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JdbcShotRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<Shot> findByNovelId(Long novelId) {
        return jdbcTemplate.query(
                "SELECT * FROM shot WHERE novel_id = ? ORDER BY sequence, id",
                new ShotRowMapper(), novelId);
    }

    @Override
    public List<Shot> findByNovelIdPaged(Long novelId, int offset, int limit) {
        // ORDER BY sequence, id：以 id 作为稳定平手键，保证分页结果确定、不重不漏
        return jdbcTemplate.query(
                "SELECT * FROM shot WHERE novel_id = ? ORDER BY sequence, id LIMIT ? OFFSET ?",
                new ShotRowMapper(), novelId, limit, offset);
    }

    @Override
    public int countByNovelId(Long novelId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shot WHERE novel_id = ?",
                Integer.class, novelId);
        return count != null ? count : 0;
    }

    @Override
    public Optional<Shot> findById(Long id) {
        List<Shot> results = jdbcTemplate.query(
                "SELECT * FROM shot WHERE id = ?", new ShotRowMapper(), id);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    @Override
    public Shot save(Shot shot) {
        if (shot.getId() == null) {
            Long newId = insert(shot);
            return findById(newId).orElse(shot);
        } else {
            update(shot);
            return findById(shot.getId()).orElse(shot);
        }
    }

    private Long insert(Shot shot) {
        jdbcTemplate.update(
                "INSERT INTO shot (novel_id, sequence, original_text, scene_description, prompt_text, tags, preset_highlights, preset_highlights_manual, state, main_image_url, alt_image_urls, error_message) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                shot.getNovelId(), shot.getSequence(), shot.getOriginalText(),
                shot.getSceneDescription(), shot.getPromptText(),
                serializeList(shot.getTags()),
                serializeHighlights(shot.getPresetHighlights()),
                shot.isPresetHighlightsManual() ? 1 : 0,
                shot.getState().name(),
                shot.getMainImageUrl(), serializeList(shot.getAltImageUrls()),
                shot.getErrorMessage()
        );
        return jdbcTemplate.queryForObject("SELECT last_insert_rowid()", Long.class);
    }

    private void update(Shot shot) {
        jdbcTemplate.update(
                "UPDATE shot SET novel_id=?, sequence=?, original_text=?, scene_description=?, prompt_text=?, tags=?, preset_highlights=?, preset_highlights_manual=?, state=?, main_image_url=?, alt_image_urls=?, error_message=? WHERE id=?",
                shot.getNovelId(), shot.getSequence(), shot.getOriginalText(),
                shot.getSceneDescription(), shot.getPromptText(),
                serializeList(shot.getTags()),
                serializeHighlights(shot.getPresetHighlights()),
                shot.isPresetHighlightsManual() ? 1 : 0,
                shot.getState().name(),
                shot.getMainImageUrl(), serializeList(shot.getAltImageUrls()),
                shot.getErrorMessage(),
                shot.getId()
        );
    }

    @Override
    public int claimForInference(Long shotId) {
        return jdbcTemplate.update(
                "UPDATE shot SET state = ?, error_message = NULL WHERE id = ? AND state IN (?, ?, ?, ?)",
                ShotState.INFERRING.name(), shotId,
                ShotState.PENDING.name(), ShotState.FAILED.name(),
                ShotState.INFERRED.name(), ShotState.GENERATED.name());
    }

    @Override
    public int claimForGeneration(Long shotId) {
        return jdbcTemplate.update(
                "UPDATE shot SET state = ?, error_message = NULL " +
                        "WHERE id = ? AND state IN (?, ?, ?) AND prompt_text IS NOT NULL AND TRIM(prompt_text) <> ''",
                ShotState.GENERATING.name(), shotId,
                ShotState.INFERRED.name(), ShotState.FAILED.name(), ShotState.GENERATED.name());
    }

    @Override
    public int completeInference(Long shotId, String promptText,
                                 List<PresetHighlight> presetHighlights,
                                 boolean presetHighlightsManual) {
        return jdbcTemplate.update(
                "UPDATE shot SET prompt_text = ?, preset_highlights = ?, preset_highlights_manual = ?, state = ?, error_message = NULL WHERE id = ? AND state = ?",
                promptText, serializeHighlights(presetHighlights),
                presetHighlightsManual ? 1 : 0,
                ShotState.INFERRED.name(), shotId, ShotState.INFERRING.name());
    }

    @Override
    public int updatePresetHighlights(Long shotId, List<PresetHighlight> presetHighlights,
                                      boolean presetHighlightsManual) {
        return jdbcTemplate.update(
                "UPDATE shot SET preset_highlights = ?, preset_highlights_manual = ? WHERE id = ?",
                serializeHighlights(presetHighlights),
                presetHighlightsManual ? 1 : 0,
                shotId);
    }

    @Override
    public int completeGeneration(Long shotId, String mainImageUrl, List<String> altImageUrls) {
        return jdbcTemplate.update(
                "UPDATE shot SET main_image_url = ?, alt_image_urls = ?, state = ?, error_message = NULL " +
                        "WHERE id = ? AND state = ?",
                mainImageUrl, serializeList(altImageUrls), ShotState.GENERATED.name(),
                shotId, ShotState.GENERATING.name());
    }

    @Override
    public int markFailed(Long shotId, ShotState fromState, String errorMessage) {
        return jdbcTemplate.update(
                "UPDATE shot SET state = ?, error_message = ? WHERE id = ? AND state = ?",
                ShotState.FAILED.name(), errorMessage, shotId, fromState.name());
    }

    @Override
    public int markGenerationFailed(Long shotId, String errorMessage) {
        return jdbcTemplate.update(
                "UPDATE shot SET state = CASE WHEN main_image_url IS NOT NULL AND TRIM(main_image_url) <> '' " +
                        "THEN ? ELSE ? END, error_message = ? WHERE id = ? AND state = ?",
                ShotState.GENERATED.name(), ShotState.FAILED.name(),
                errorMessage, shotId, ShotState.GENERATING.name());
    }

    @Override
    public void updateSequence(Long shotId, int sequence) {
        jdbcTemplate.update("UPDATE shot SET sequence = ? WHERE id = ?", sequence, shotId);
    }

    @Override
    public void deleteById(Long id) {
        jdbcTemplate.update("DELETE FROM shot WHERE id = ?", id);
    }

    @Override
    public void deleteByNovelId(Long novelId) {
        jdbcTemplate.update("DELETE FROM shot WHERE novel_id = ?", novelId);
    }

    private String serializeList(List<String> list) {
        if (list == null || list.isEmpty()) return "";
        return String.join("|", list);
    }

    private List<String> deserializeList(String s) {
        if (s == null || s.isEmpty()) return new ArrayList<>();
        return Arrays.stream(s.split("\\|"))
                .map(String::trim)
                .filter(v -> !v.isEmpty())
                .collect(Collectors.toList());
    }

    private String serializeHighlights(List<PresetHighlight> highlights) {
        ArrayNode array = objectMapper.createArrayNode();
        if (highlights != null) {
            for (PresetHighlight highlight : highlights) {
                if (highlight == null || highlight.getType() == null) continue;
                String name = highlight.getName() == null ? "" : highlight.getName().trim();
                if (name.isEmpty()) continue;
                ObjectNode node = array.addObject();
                node.put("type", highlight.getType().name());
                node.put("name", name);
            }
        }
        try {
            return objectMapper.writeValueAsString(array);
        } catch (Exception e) {
            return "[]";
        }
    }

    private List<PresetHighlight> deserializeHighlights(String json) {
        List<PresetHighlight> result = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return result;
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root == null || !root.isArray()) return result;
            for (JsonNode node : root) {
                String rawType = node.path("type").asText("");
                PresetType type = PresetType.fromString(rawType);
                String name = node.path("name").asText("").trim();
                if (type == null || name.isEmpty()) continue;
                PresetHighlight highlight = new PresetHighlight(type, name);
                if (!result.contains(highlight)) {
                    result.add(highlight);
                }
            }
        } catch (Exception e) {
            return result;
        }
        return result;
    }

    private class ShotRowMapper implements RowMapper<Shot> {
        @Override
        public Shot mapRow(ResultSet rs, int rowNum) throws SQLException {
            return Shot.builder()
                    .id(rs.getLong("id"))
                    .novelId(rs.getLong("novel_id"))
                    .sequence(rs.getInt("sequence"))
                    .originalText(rs.getString("original_text"))
                    .sceneDescription(rs.getString("scene_description"))
                    .promptText(rs.getString("prompt_text"))
                    .tags(deserializeList(rs.getString("tags")))
                    .presetHighlights(deserializeHighlights(rs.getString("preset_highlights")))
                    .presetHighlightsManual(rs.getInt("preset_highlights_manual") != 0)
                    .state(ShotState.valueOf(rs.getString("state")))
                    .mainImageUrl(rs.getString("main_image_url"))
                    .altImageUrls(deserializeList(rs.getString("alt_image_urls")))
                    .errorMessage(rs.getString("error_message"))
                    .build();
        }
    }
}
