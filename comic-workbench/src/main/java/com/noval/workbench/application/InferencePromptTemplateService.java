package com.noval.workbench.application;

import com.noval.workbench.domain.model.ComicSetting;
import com.noval.workbench.domain.model.Preset;
import com.noval.workbench.domain.model.PresetItem;
import com.noval.workbench.domain.model.PresetType;
import com.noval.workbench.domain.model.Prompt;
import com.noval.workbench.domain.model.Shot;
import com.noval.workbench.domain.repository.ComicSettingRepository;
import com.noval.workbench.domain.repository.PromptRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 推理提示词模板解析、选择与渲染。
 */
@Service
public class InferencePromptTemplateService {

    private static final int NEIGHBOR_LIMIT = 30;

    private final PromptRepository promptRepository;
    private final ComicSettingRepository comicSettingRepository;

    public InferencePromptTemplateService(PromptRepository promptRepository,
                                          ComicSettingRepository comicSettingRepository) {
        this.promptRepository = promptRepository;
        this.comicSettingRepository = comicSettingRepository;
    }

    /**
     * 解析本次推理实际使用的模板：
     * 本次显式传入 > 小说漫画设置默认模板 > 内置默认模板。
     */
    public Prompt resolve(Long novelId, Long requestedTemplateId) {
        Long templateId = requestedTemplateId;
        if (templateId == null && novelId != null) {
            Optional<ComicSetting> settingOpt = comicSettingRepository.findByNovelId(novelId);
            if (settingOpt.isPresent()) {
                templateId = settingOpt.get().getInferencePromptTemplateId();
            }
        }
        if (templateId != null) {
            Prompt prompt = promptRepository.findById(templateId)
                    .orElseThrow(() -> new IllegalArgumentException("所选推理模板不存在或已被删除，请重新选择"));
            requireInferenceTemplate(prompt);
            return prompt;
        }
        return defaultTemplate();
    }

    /**
     * 渲染模板，返回可直接发送给聊天模型的 system / user 文本。
     */
    public RenderedPrompt render(Prompt template, Preset preset, List<Shot> allShots, Shot currentShot) {
        InferencePromptTemplateSupport.ParsedTemplate parsed =
                InferencePromptTemplateSupport.parse(template.getContent());
        String plotSummary = preset != null && preset.getPlotSummary() != null
                ? preset.getPlotSummary().trim() : "";
        String globalPresets = formatGlobalPresets(preset);
        String previousShots = formatNeighborShots(allShots, currentShot, true);
        String currentShotText = currentShot != null && currentShot.getOriginalText() != null
                ? currentShot.getOriginalText().trim() : "";
        String nextShots = formatNeighborShots(allShots, currentShot, false);

        InferencePromptTemplateSupport.RenderValues values = new InferencePromptTemplateSupport.RenderValues(
                plotSummary, globalPresets, previousShots, currentShotText, nextShots);
        String systemPrompt = InferencePromptTemplateSupport.render(parsed.getSystemPrompt(), values);
        String userPrompt = InferencePromptTemplateSupport.render(parsed.getUserPrompt(), values);
        return new RenderedPrompt(systemPrompt, userPrompt);
    }

    /**
     * 校验指定提示词可作为推理模板使用。
     */
    public void requireInferenceTemplate(Prompt prompt) {
        if (prompt == null) {
            throw new IllegalArgumentException("所选推理模板不存在或已被删除，请重新选择");
        }
        String category = prompt.getCategory() == null ? "" : prompt.getCategory().trim();
        if (!InferencePromptTemplateSupport.CATEGORY.equals(category)) {
            throw new IllegalArgumentException("所选提示词不是推理模板，请重新选择");
        }
        InferencePromptTemplateSupport.parse(prompt.getContent());
    }

    private Prompt defaultTemplate() {
        List<Prompt> templates = promptRepository.findByCategory(InferencePromptTemplateSupport.CATEGORY);
        if (templates != null) {
            for (Prompt prompt : templates) {
                if (prompt != null && InferencePromptTemplateSupport.DEFAULT_TITLE.equals(
                        prompt.getTitle() == null ? null : prompt.getTitle().trim())) {
                    requireInferenceTemplate(prompt);
                    return prompt;
                }
            }
        }
        // 默认模板行不存在时仍使用 classpath 内置模板，保证未配置小说可以推理
        String content = InferencePromptTemplateSupport.loadBundledDefaultContent();
        InferencePromptTemplateSupport.parse(content);
        return Prompt.builder()
                .title(InferencePromptTemplateSupport.DEFAULT_TITLE)
                .category(InferencePromptTemplateSupport.CATEGORY)
                .content(content)
                .build();
    }

    private String formatGlobalPresets(Preset preset) {
        if (preset == null) {
            return "";
        }
        List<String> groups = new ArrayList<>();
        appendPresetGroup(groups, PresetType.CHARACTER, preset.getCharacters());
        appendPresetGroup(groups, PresetType.SCENE, preset.getScenes());
        appendPresetGroup(groups, PresetType.PROP, preset.getProps());
        return String.join("\n", groups);
    }

    private void appendPresetGroup(List<String> groups, PresetType type, List<PresetItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        StringBuilder group = new StringBuilder();
        for (PresetItem item : items) {
            if (item == null) {
                continue;
            }
            String name = item.getName() == null ? "" : item.getName().trim();
            String desc = item.getDescription() == null ? "" : item.getDescription().trim();
            if (name.isEmpty() && desc.isEmpty()) {
                continue;
            }
            if (group.length() > 0) {
                group.append('\n');
            }
            group.append("- [").append(type.getLabel()).append("预设] ");
            if (name.isEmpty()) {
                group.append(desc);
            } else if (desc.isEmpty()) {
                group.append(name);
            } else {
                group.append(name).append(": ").append(desc);
            }
        }
        if (group.length() > 0) {
            groups.add(group.toString());
        }
    }

    private String formatNeighborShots(List<Shot> allShots, Shot currentShot, boolean previous) {
        if (allShots == null || allShots.isEmpty() || currentShot == null) {
            return "";
        }
        int currentIndex = -1;
        for (int i = 0; i < allShots.size(); i++) {
            Shot candidate = allShots.get(i);
            if (candidate == null) {
                continue;
            }
            if (currentShot.getId() != null && currentShot.getId().equals(candidate.getId())) {
                currentIndex = i;
                break;
            }
        }
        if (currentIndex < 0) {
            return "";
        }
        List<String> lines = new ArrayList<>();
        if (previous) {
            int from = Math.max(0, currentIndex - NEIGHBOR_LIMIT);
            for (int i = from; i < currentIndex; i++) {
                Shot candidate = allShots.get(i);
                lines.add(candidate == null || candidate.getOriginalText() == null
                        ? "" : candidate.getOriginalText());
            }
        } else {
            int to = Math.min(allShots.size(), currentIndex + 1 + NEIGHBOR_LIMIT);
            for (int i = currentIndex + 1; i < to; i++) {
                Shot candidate = allShots.get(i);
                lines.add(candidate == null || candidate.getOriginalText() == null
                        ? "" : candidate.getOriginalText());
            }
        }
        return String.join("\n", lines);
    }

    public static final class RenderedPrompt {
        private final String systemPrompt;
        private final String userPrompt;

        public RenderedPrompt(String systemPrompt, String userPrompt) {
            this.systemPrompt = systemPrompt;
            this.userPrompt = userPrompt;
        }

        public String getSystemPrompt() { return systemPrompt; }
        public String getUserPrompt() { return userPrompt; }
    }
}
