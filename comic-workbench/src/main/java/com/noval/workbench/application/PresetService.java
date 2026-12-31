package com.noval.workbench.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.noval.gateway.application.ChatService;
import com.noval.gateway.application.ImageGenService;
import com.noval.gateway.domain.model.ChatCommand;
import com.noval.gateway.domain.model.ChatResult;
import com.noval.gateway.domain.model.ImageGenCommand;
import com.noval.gateway.domain.model.ImageGenResult;
import com.noval.workbench.domain.model.ArtStyle;
import com.noval.workbench.domain.model.ComicSetting;
import com.noval.workbench.domain.model.Novel;
import com.noval.workbench.domain.model.Preset;
import com.noval.workbench.domain.model.PresetItem;
import com.noval.workbench.domain.model.PresetType;
import com.noval.workbench.domain.model.Prompt;
import com.noval.workbench.domain.repository.ArtStyleRepository;
import com.noval.workbench.domain.repository.ComicSettingRepository;
import com.noval.workbench.domain.repository.NovelRepository;
import com.noval.workbench.domain.repository.PresetRepository;
import com.noval.workbench.domain.repository.PromptRepository;
import com.noval.workbench.infrastructure.storage.CloudImageStorage;
import com.noval.workbench.infrastructure.storage.LocalImageStorage;
import com.noval.workbench.interfaces.rest.dto.PresetImageRequest;
import com.noval.workbench.interfaces.rest.dto.PresetImageSelectRequest;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 预设应用服务
 */
@Service
public class PresetService {

    /** 剧情推理提示词模板占位符 */
    public static final String PLOT_CONTENT_PLACEHOLDER = "{小说完整内容}";

    /** 角色推理提示词模板占位符 */
    public static final String CHARACTER_PLOT_SUMMARY_PLACEHOLDER = "{剧情梗概推理结果}";
    public static final String CHARACTER_CONTENT_PLACEHOLDER = "{小说内容}";

    /** 场景推理提示词模板占位符 */
    public static final String SCENE_PLOT_SUMMARY_PLACEHOLDER = "{剧情梗概}";
    public static final String SCENE_CONTENT_PLACEHOLDER = "{小说内容}";

    /** 道具推理提示词模板占位符 */
    public static final String PROP_PLOT_SUMMARY_PLACEHOLDER = "{剧情梗概}";
    public static final String PROP_CONTENT_PLACEHOLDER = "{小说内容}";

    /** 默认剧情推理提示词模板 */
    public static final String DEFAULT_PLOT_PROMPT_TEMPLATE =
            "请阅读以下小说内容，并在200字以内生成一个剧情梗概。\n"
                    + "重点概括核心冲突、主要人物关系和故事走向。不要包含无关细节。\n\n"
                    + "小说内容：\n"
                    + PLOT_CONTENT_PLACEHOLDER;

    /** 默认智能角色推理提示词模板 */
    public static final String DEFAULT_CHARACTER_PROMPT_TEMPLATE =
            loadPromptTemplate("prompts/character-prompt.txt");

    /** 默认智能场景推理提示词模板 */
    public static final String DEFAULT_SCENE_PROMPT_TEMPLATE =
            loadPromptTemplate("prompts/scene-prompt.txt");

    /** 默认智能道具推理提示词模板 */
    public static final String DEFAULT_PROP_PROMPT_TEMPLATE =
            loadPromptTemplate("prompts/prop-prompt.txt");

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final PresetRepository presetRepository;
    private final NovelRepository novelRepository;
    private final ComicSettingRepository comicSettingRepository;
    private final GatewayModelCatalogService modelCatalogService;
    private final ChatService chatService;
    private final ImageGenService imageGenService;
    private final LocalImageStorage localImageStorage;
    private final CloudImageStorage cloudImageStorage;
    private final PromptRepository promptRepository;
    private final ArtStyleRepository artStyleRepository;

    public PresetService(PresetRepository presetRepository,
                         NovelRepository novelRepository,
                         ComicSettingRepository comicSettingRepository,
                         GatewayModelCatalogService modelCatalogService,
                         ChatService chatService,
                         ImageGenService imageGenService,
                         LocalImageStorage localImageStorage,
                         CloudImageStorage cloudImageStorage,
                         PromptRepository promptRepository,
                         ArtStyleRepository artStyleRepository) {
        this.presetRepository = presetRepository;
        this.novelRepository = novelRepository;
        this.comicSettingRepository = comicSettingRepository;
        this.modelCatalogService = modelCatalogService;
        this.chatService = chatService;
        this.imageGenService = imageGenService;
        this.localImageStorage = localImageStorage;
        this.cloudImageStorage = cloudImageStorage;
        this.promptRepository = promptRepository;
        this.artStyleRepository = artStyleRepository;
    }

    public Optional<Preset> getByNovelId(Long novelId) {
        return presetRepository.findByNovelId(novelId);
    }

    public Preset save(Preset preset) {
        return presetRepository.save(preset);
    }

    public void deleteByNovelId(Long novelId) {
        presetRepository.deleteByNovelId(novelId);
    }

    /**
     * 根据小说正文推理剧情梗概。
     * 使用漫画设置中选择的文本模型，要求输出中文剧情梗概。
     */
    public String inferPlotSummary(Long novelId) {
        Novel novel = novelRepository.findById(novelId)
                .orElseThrow(() -> new NoSuchElementException("小说不存在: " + novelId));
        String content = novel.getContent();
        if (content == null || content.trim().isEmpty()) {
            throw new IllegalArgumentException("小说内容为空，无法推理剧情梗概");
        }

        String modelId = requireTextModel(novelId);

        String template = presetRepository.findByNovelId(novelId)
                .map(Preset::getPlotPromptTemplate)
                .filter(t -> t != null && !t.trim().isEmpty())
                .orElse(DEFAULT_PLOT_PROMPT_TEMPLATE);
        String userPrompt = renderPlotPrompt(template, content.trim());

        ChatCommand command = ChatCommand.builder()
                .model(modelId)
                .messages(Collections.singletonList(
                        ChatCommand.Message.ofText("user", userPrompt)))
                .temperature(0.7)
                .maxTokens(1000)
                .stream(false)
                .build();

        ChatResult result = chatService.chat(command);
        if (result == null) {
            throw new IllegalStateException("剧情梗概推理失败: 推理服务未返回结果");
        }
        if (!result.isSuccess()) {
            throw new IllegalStateException("剧情梗概推理失败: "
                    + (result.getError() != null ? result.getError() : "未知错误"));
        }
        String summary = cleanMarkdownCodeBlock(result.getContent());
        if (summary.isEmpty()) {
            throw new IllegalStateException("剧情梗概推理失败: 模型未返回有效内容");
        }
        return summary;
    }

    /**
     * 智能推理小说角色：调用漫画设置中选择的文本模型，
     * 结合剧情梗概与小说正文生成适合 AI 生图的角色视觉描述。
     */
    public List<PresetItem> inferCharacters(Long novelId) {
        return inferCharacters(novelId, null);
    }

    /**
     * 智能推理小说角色（使用指定模板）：调用漫画设置中选择的文本模型，
     * 结合剧情梗概与小说正文生成适合 AI 生图的角色视觉描述。
     */
    public List<PresetItem> inferCharacters(Long novelId, Long templateId) {
        Novel novel = novelRepository.findById(novelId)
                .orElseThrow(() -> new NoSuchElementException("小说不存在: " + novelId));
        String content = novel.getContent();
        if (content == null || content.trim().isEmpty()) {
            throw new IllegalArgumentException("小说内容为空，无法推理角色");
        }

        String modelId = requireTextModel(novelId);

        Optional<Preset> presetOpt = presetRepository.findByNovelId(novelId);
        String template = resolvePromptTemplate(templateId, presetOpt
                .map(Preset::getCharacterPromptTemplate)
                .filter(t -> t != null && !t.trim().isEmpty())
                .orElse(DEFAULT_CHARACTER_PROMPT_TEMPLATE));
        String plotSummary = presetOpt.map(Preset::getPlotSummary).orElse("").trim();
        String userPrompt = renderCharacterPrompt(template, plotSummary, content.trim());

        ChatCommand command = ChatCommand.builder()
                .model(modelId)
                .messages(Collections.singletonList(
                        ChatCommand.Message.ofText("user", userPrompt)))
                .temperature(0.7)
                .maxTokens(4000)
                .stream(false)
                .build();

        ChatResult result = chatService.chat(command);
        if (result == null) {
            throw new IllegalStateException("角色推理失败: 推理服务未返回结果");
        }
        if (!result.isSuccess()) {
            throw new IllegalStateException("角色推理失败: "
                    + (result.getError() != null ? result.getError() : "未知错误"));
        }
        List<PresetItem> items = parseGeneratedItems(
                result.getContent(), PresetType.CHARACTER, "角色推理失败");
        if (items.isEmpty()) {
            throw new IllegalStateException("角色推理失败: 模型未返回有效角色");
        }
        return items;
    }

    /**
     * 智能推理小说主要场景：依据小说正文与剧情梗概生成带时段锚定的场景描述。
     */
    public List<PresetItem> inferScenes(Long novelId) {
        return inferScenes(novelId, null);
    }

    /**
     * 智能推理小说主要场景（使用指定模板）：依据小说正文与剧情梗概生成带时段锚定的场景描述。
     */
    public List<PresetItem> inferScenes(Long novelId, Long templateId) {
        Novel novel = novelRepository.findById(novelId)
                .orElseThrow(() -> new NoSuchElementException("小说不存在: " + novelId));
        String content = novel.getContent();
        if (content == null || content.trim().isEmpty()) {
            throw new IllegalArgumentException("小说内容为空，无法推理场景");
        }

        String modelId = requireTextModel(novelId);

        Optional<Preset> presetOpt = presetRepository.findByNovelId(novelId);
        String template = resolvePromptTemplate(templateId, presetOpt
                .map(Preset::getScenePromptTemplate)
                .filter(t -> t != null && !t.trim().isEmpty())
                .orElse(DEFAULT_SCENE_PROMPT_TEMPLATE));
        String plotSummary = presetOpt.map(Preset::getPlotSummary).orElse("").trim();
        String userPrompt = renderScenePrompt(template, plotSummary, content.trim());

        ChatCommand command = ChatCommand.builder()
                .model(modelId)
                .messages(Collections.singletonList(
                        ChatCommand.Message.ofText("user", userPrompt)))
                .temperature(0.7)
                .maxTokens(4000)
                .stream(false)
                .build();

        ChatResult result = chatService.chat(command);
        if (result == null) {
            throw new IllegalStateException("场景推理失败: 推理服务未返回结果");
        }
        if (!result.isSuccess()) {
            throw new IllegalStateException("场景推理失败: "
                    + (result.getError() != null ? result.getError() : "未知错误"));
        }
        return parseGeneratedItems(result.getContent(), PresetType.SCENE, "场景推理失败");
    }

    /**
     * 智能推理小说主要道具：依据小说正文与剧情梗概生成道具视觉描述，无主要道具时返回空列表。
     */
    public List<PresetItem> inferProps(Long novelId) {
        return inferProps(novelId, null);
    }

    /**
     * 智能推理小说主要道具（使用指定模板）：依据小说正文与剧情梗概生成道具视觉描述，无主要道具时返回空列表。
     */
    public List<PresetItem> inferProps(Long novelId, Long templateId) {
        Novel novel = novelRepository.findById(novelId)
                .orElseThrow(() -> new NoSuchElementException("小说不存在: " + novelId));
        String content = novel.getContent();
        if (content == null || content.trim().isEmpty()) {
            throw new IllegalArgumentException("小说内容为空，无法推理道具");
        }

        String modelId = requireTextModel(novelId);

        Optional<Preset> presetOpt = presetRepository.findByNovelId(novelId);
        String template = resolvePromptTemplate(templateId, presetOpt
                .map(Preset::getPropPromptTemplate)
                .filter(t -> t != null && !t.trim().isEmpty())
                .orElse(DEFAULT_PROP_PROMPT_TEMPLATE));
        String plotSummary = presetOpt.map(Preset::getPlotSummary).orElse("").trim();
        String userPrompt = renderPropPrompt(template, plotSummary, content.trim());

        ChatCommand command = ChatCommand.builder()
                .model(modelId)
                .messages(Collections.singletonList(
                        ChatCommand.Message.ofText("user", userPrompt)))
                .temperature(0.7)
                .maxTokens(3000)
                .stream(false)
                .build();

        ChatResult result = chatService.chat(command);
        if (result == null) {
            throw new IllegalStateException("道具推理失败: 推理服务未返回结果");
        }
        if (!result.isSuccess()) {
            throw new IllegalStateException("道具推理失败: "
                    + (result.getError() != null ? result.getError() : "未知错误"));
        }
        return parseGeneratedItems(result.getContent(), PresetType.PROP, "道具推理失败");
    }

    /**
     * 为单个角色/场景/道具预设生成形象图，并把图片地址回写到该小说的预设中。
     */
    public PresetItem generatePresetImage(PresetImageRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("形象生成参数不能为空");
        }
        if (request.getNovelId() == null) {
            throw new IllegalArgumentException("缺少小说 ID");
        }
        novelRepository.findById(request.getNovelId())
                .orElseThrow(() -> new NoSuchElementException("小说不存在: " + request.getNovelId()));

        PresetType type = PresetType.fromString(request.getType());
        if (type == null) {
            throw new IllegalArgumentException("非法类型: " + request.getType());
        }
        String name = request.getName() == null ? "" : request.getName().trim();
        String description = request.getDescription() == null ? "" : request.getDescription().trim();
        if (name.isEmpty() && description.isEmpty()) {
            throw new IllegalArgumentException("预设名称和描述不能同时为空");
        }

        modelCatalogService.requireImageModel(request.getImageModelId());
        String modelId = request.getImageModelId().trim();

        String stylePrompt = request.getStylePrompt() == null ? "" : request.getStylePrompt().trim();
        if (stylePrompt.isEmpty() && request.getStyleId() != null) {
            ArtStyle style = artStyleRepository.findById(request.getStyleId()).orElse(null);
            if (style != null) {
                String resolved = type == PresetType.CHARACTER
                        ? style.getDescription()
                        : style.getSceneDescription();
                stylePrompt = resolved == null ? "" : resolved.trim();
            }
        }
        StringBuilder promptBuilder = new StringBuilder();
        if (!description.isEmpty()) {
            promptBuilder.append(description);
        } else {
            promptBuilder.append(name);
        }
        if (!stylePrompt.isEmpty()) {
            promptBuilder.append("，").append(stylePrompt);
        }
        if (type == PresetType.SCENE || type == PresetType.PROP) {
            String suffix = resolvePresetImageSuffix(type);
            if (!suffix.isEmpty()) {
                promptBuilder.append("，").append(suffix);
            }
        }
        String prompt = promptBuilder.toString();

        String size = mapAspectRatioToSize(request.getAspectRatio());
        ImageGenCommand command = ImageGenCommand.builder()
                .model(modelId)
                .prompt(prompt)
                .n(1)
                .size(size)
                .responseFormat("url")
                .build();

        ImageGenResult result = imageGenService.generate(command);
        if (result == null) {
            throw new IllegalStateException("形象生成失败: 生图服务未返回结果");
        }
        if (!result.isSuccess()) {
            throw new IllegalStateException("形象生成失败: "
                    + (result.getError() != null ? result.getError() : "生图服务返回错误"));
        }

        String imageUrl = collectImageUrl(result);
        if (imageUrl == null || imageUrl.isEmpty()) {
            throw new IllegalStateException("形象生成失败: 生图服务未返回图片");
        }

        PresetItem updated = persistPresetImage(request.getNovelId(), type, name, description, imageUrl);
        if (updated != null) {
            return updated;
        }
        return new PresetItem(name, description, type, imageUrl);
    }

    /**
     * 读取公共生图后缀分类与对应类型（场景/道具）后缀分类下的所有非空提示词，
     * 按分类先后、id 升序用中文逗号拼接。
     */
    private String resolvePresetImageSuffix(PresetType type) {
        StringBuilder sb = new StringBuilder();
        appendCategoryContents(sb, PresetImageSuffixPromptSeeder.COMMON_CATEGORY);
        appendCategoryContents(sb, type == PresetType.SCENE
                ? PresetImageSuffixPromptSeeder.SCENE_CATEGORY
                : PresetImageSuffixPromptSeeder.PROP_CATEGORY);
        return sb.toString();
    }

    private void appendCategoryContents(StringBuilder sb, String category) {
        List<Prompt> prompts = promptRepository.findByCategory(category);
        if (prompts == null || prompts.isEmpty()) {
            return;
        }
        List<Prompt> sorted = new ArrayList<>(prompts);
        sorted.sort(Comparator.comparing(Prompt::getId, Comparator.nullsLast(Long::compareTo)));
        for (Prompt p : sorted) {
            if (p == null || p.getContent() == null) continue;
            String content = p.getContent().trim();
            if (content.isEmpty()) continue;
            if (sb.length() > 0) sb.append("，");
            sb.append(content);
        }
    }

    /**
     * 将小说预设中每个条目的当前主图（imageUrl）上传到云盘（默认七牛云），
     * 并把 imageUrl 以及 imageUrls 中同一张图的链接替换为云盘路径。
     */
    public Preset uploadPresetImagesToCloud(Long novelId) {
        if (novelId == null) {
            throw new IllegalArgumentException("缺少小说 ID");
        }
        novelRepository.findById(novelId)
                .orElseThrow(() -> new NoSuchElementException("小说不存在: " + novelId));
        Preset preset = presetRepository.findByNovelId(novelId)
                .orElseThrow(() -> new NoSuchElementException("预设不存在: " + novelId));
        if (!cloudImageStorage.isConfigured()) {
            throw new IllegalStateException("七牛云未配置，请设置 gateway.qiniu.access-key / secret-key / bucket / domain");
        }

        Map<String, String> uploadedCache = new HashMap<>();
        List<PresetItem> characters = uploadItemImages(preset.getCharacters(), uploadedCache);
        List<PresetItem> scenes = uploadItemImages(preset.getScenes(), uploadedCache);
        List<PresetItem> props = uploadItemImages(preset.getProps(), uploadedCache);
        Preset updated = new Preset.Builder()
                .id(preset.getId())
                .novelId(preset.getNovelId())
                .plotSummary(preset.getPlotSummary())
                .plotPromptTemplate(preset.getPlotPromptTemplate())
                .characterPromptTemplate(preset.getCharacterPromptTemplate())
                .scenePromptTemplate(preset.getScenePromptTemplate())
                .propPromptTemplate(preset.getPropPromptTemplate())
                .characters(characters)
                .scenes(scenes)
                .props(props)
                .build();
        return presetRepository.save(updated);
    }

    private List<PresetItem> uploadItemImages(List<PresetItem> items, Map<String, String> uploadedCache) {
        List<PresetItem> result = new ArrayList<>();
        if (items == null) {
            return result;
        }
        for (PresetItem item : items) {
            if (item == null) {
                result.add(null);
                continue;
            }
            String oldMain = item.getImageUrl() == null ? "" : item.getImageUrl().trim();
            if (oldMain.isEmpty()) {
                result.add(item);
                continue;
            }
            // 仅上传当前 imageUrl 对应的图片，imageUrls 中的其他图片保持不变
            String newMain = uploadCloudUrl(oldMain, uploadedCache);
            result.add(new PresetItem(item.getName(), item.getDescription(), item.getType(),
                    newMain, item.getImageUrls()));
        }
        return result;
    }

    private String uploadCloudUrl(String url, Map<String, String> uploadedCache) {
        String cached = uploadedCache.get(url);
        if (cached != null) {
            return cached;
        }
        String cloudUrl = cloudImageStorage.upload(url);
        uploadedCache.put(url, cloudUrl);
        return cloudUrl;
    }

    /**
     * 手动切换预设条目的主图（imageUrl），候选图来自该条目的 imageUrls。
     */
    public PresetItem selectPresetImage(PresetImageSelectRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("切换主图参数不能为空");
        }
        if (request.getNovelId() == null) {
            throw new IllegalArgumentException("缺少小说 ID");
        }
        PresetType type = PresetType.fromString(request.getType());
        if (type == null) {
            throw new IllegalArgumentException("非法类型: " + request.getType());
        }
        String name = request.getName() == null ? "" : request.getName().trim();
        String imageUrl = request.getImageUrl() == null ? "" : request.getImageUrl().trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("缺少预设名称");
        }
        if (imageUrl.isEmpty()) {
            throw new IllegalArgumentException("缺少要切换的图片地址");
        }
        Preset preset = presetRepository.findByNovelId(request.getNovelId())
                .orElseThrow(() -> new NoSuchElementException("预设不存在: " + request.getNovelId()));

        List<PresetItem> characters = selectItemImage(preset.getCharacters(), type, name, imageUrl);
        List<PresetItem> scenes = selectItemImage(preset.getScenes(), type, name, imageUrl);
        List<PresetItem> props = selectItemImage(preset.getProps(), type, name, imageUrl);
        Preset updated = new Preset.Builder()
                .id(preset.getId())
                .novelId(preset.getNovelId())
                .plotSummary(preset.getPlotSummary())
                .plotPromptTemplate(preset.getPlotPromptTemplate())
                .characterPromptTemplate(preset.getCharacterPromptTemplate())
                .scenePromptTemplate(preset.getScenePromptTemplate())
                .propPromptTemplate(preset.getPropPromptTemplate())
                .characters(characters)
                .scenes(scenes)
                .props(props)
                .build();
        presetRepository.save(updated);

        List<PresetItem> targetList = type == PresetType.CHARACTER ? characters
                : type == PresetType.SCENE ? scenes : props;
        for (PresetItem item : targetList) {
            if (item != null && item.getType() == type && Objects.equals(item.getName(), name)
                    && Objects.equals(item.getImageUrl(), imageUrl)) {
                return item;
            }
        }
        throw new NoSuchElementException("预设条目不存在: " + name);
    }

    private List<PresetItem> selectItemImage(List<PresetItem> items, PresetType type,
                                             String name, String imageUrl) {
        List<PresetItem> result = new ArrayList<>();
        if (items == null) {
            return result;
        }
        for (PresetItem item : items) {
            if (item == null || (item.getType() != null && item.getType() != type)
                    || !Objects.equals(item.getName(), name)) {
                result.add(item);
                continue;
            }
            if (!item.getImageUrls().contains(imageUrl) && !Objects.equals(item.getImageUrl(), imageUrl)) {
                throw new IllegalArgumentException("该图片不属于当前预设: " + imageUrl);
            }
            List<String> urls = new ArrayList<>(item.getImageUrls());
            if (!urls.contains(imageUrl)) {
                urls.add(imageUrl);
            }
            result.add(new PresetItem(item.getName(), item.getDescription(),
                    item.getType() != null ? item.getType() : type, imageUrl, urls));
        }
        return result;
    }

    private String collectImageUrl(ImageGenResult result) {
        if (result.getUrls() != null) {
            for (String url : result.getUrls()) {
                if (url != null && !url.trim().isEmpty()) {
                    return url.trim();
                }
            }
        }
        if (result.getBase64Data() != null) {
            for (String base64 : result.getBase64Data()) {
                if (base64 != null && !base64.trim().isEmpty()) {
                    return localImageStorage.saveBase64Png(base64);
                }
            }
        }
        return null;
    }

    private PresetItem persistPresetImage(Long novelId, PresetType type, String name,
                                          String description, String imageUrl) {
        Optional<Preset> presetOpt = presetRepository.findByNovelId(novelId);
        if (!presetOpt.isPresent()) {
            return null;
        }
        Preset preset = presetOpt.get();
        List<PresetItem> characters = replaceItemImage(preset.getCharacters(), type, name, description, imageUrl);
        List<PresetItem> scenes = replaceItemImage(preset.getScenes(), type, name, description, imageUrl);
        List<PresetItem> props = replaceItemImage(preset.getProps(), type, name, description, imageUrl);
        Preset updated = new Preset.Builder()
                .id(preset.getId())
                .novelId(preset.getNovelId())
                .plotSummary(preset.getPlotSummary())
                .plotPromptTemplate(preset.getPlotPromptTemplate())
                .characterPromptTemplate(preset.getCharacterPromptTemplate())
                .scenePromptTemplate(preset.getScenePromptTemplate())
                .propPromptTemplate(preset.getPropPromptTemplate())
                .characters(characters)
                .scenes(scenes)
                .props(props)
                .build();
        presetRepository.save(updated);

        List<PresetItem> targetList = type == PresetType.CHARACTER ? characters
                : type == PresetType.SCENE ? scenes : props;
        for (PresetItem item : targetList) {
            if (item != null && (item.getType() == null || item.getType() == type)
                    && Objects.equals(item.getName(), name)) {
                return item;
            }
        }
        return null;
    }

    private List<PresetItem> replaceItemImage(List<PresetItem> items, PresetType type,
                                              String name, String description, String imageUrl) {
        List<PresetItem> result = new ArrayList<>();
        if (items != null) {
            for (PresetItem item : items) {
                result.add(item);
            }
        }
        int targetIndex = -1;
        for (int i = 0; i < result.size(); i++) {
            PresetItem item = result.get(i);
            if (item == null || (item.getType() != null && item.getType() != type)) {
                continue;
            }
            if (Objects.equals(item.getName(), name)
                    && Objects.equals(item.getDescription(), description)) {
                targetIndex = i;
                break;
            }
        }
        if (targetIndex < 0) {
            for (int i = 0; i < result.size(); i++) {
                PresetItem item = result.get(i);
                if (item != null
                        && (item.getType() == null || item.getType() == type)
                        && Objects.equals(item.getName(), name)) {
                    targetIndex = i;
                    break;
                }
            }
        }
        if (targetIndex >= 0) {
            PresetItem old = result.get(targetIndex);
            List<String> mergedUrls = new ArrayList<>(old.getImageUrls());
            if (!mergedUrls.contains(imageUrl)) {
                mergedUrls.add(imageUrl);
            }
            result.set(targetIndex, new PresetItem(
                    old.getName(), old.getDescription(),
                    old.getType() != null ? old.getType() : type, imageUrl, mergedUrls));
        }
        return result;
    }

    private String mapAspectRatioToSize(String aspectRatio) {
        String ratio = aspectRatio == null ? "" : aspectRatio.trim();
        if (ratio.isEmpty()) {
            ratio = "9:16";
        }
        switch (ratio) {
            case "9:16":
                return "1024x1792";
            case "4:3":
                return "1024x768";
            case "1:1":
                return "1024x1024";
            default:
                return "1024x1024";
        }
    }

    private String requireTextModel(Long novelId) {
        ComicSetting setting = comicSettingRepository.findByNovelId(novelId).orElse(null);
        String modelId = setting != null ? setting.getTextModelId() : null;
        modelCatalogService.requireChatModel(modelId);
        return modelId.trim();
    }

    /**
     * 将模板中的 {小说完整内容} 替换为小说正文；若模板未包含占位符，则自动在末尾追加正文。
     */
    private String renderPlotPrompt(String template, String content) {
        String prompt = template.replace(PLOT_CONTENT_PLACEHOLDER, content);
        if (!template.contains(PLOT_CONTENT_PLACEHOLDER)) {
            prompt = prompt + "\n\n小说内容：\n" + content;
        }
        return prompt;
    }

    /**
     * 渲染角色推理提示词：替换剧情梗概与小说内容占位符。
     */
    private String renderCharacterPrompt(String template, String plotSummary, String content) {
        String prompt = template
                .replace(CHARACTER_PLOT_SUMMARY_PLACEHOLDER, plotSummary)
                .replace(PLOT_CONTENT_PLACEHOLDER, content)
                .replace(CHARACTER_CONTENT_PLACEHOLDER, content);
        if (!template.contains(CHARACTER_CONTENT_PLACEHOLDER)
                && !template.contains(PLOT_CONTENT_PLACEHOLDER)) {
            prompt = prompt + "\n\n小说内容：\n" + content;
        }
        return prompt;
    }

    /**
     * 渲染场景推理提示词：替换剧情梗概与小说内容占位符。
     */
    private String renderScenePrompt(String template, String plotSummary, String content) {
        String prompt = template
                .replace(SCENE_PLOT_SUMMARY_PLACEHOLDER, plotSummary)
                .replace(PLOT_CONTENT_PLACEHOLDER, content)
                .replace(SCENE_CONTENT_PLACEHOLDER, content);
        if (!template.contains(SCENE_CONTENT_PLACEHOLDER)
                && !template.contains(PLOT_CONTENT_PLACEHOLDER)) {
            prompt = prompt + "\n\n分镜脚本节选：\n" + content;
        }
        return prompt;
    }

    /**
     * 渲染道具推理提示词：替换剧情梗概与小说内容占位符。
     */
    private String renderPropPrompt(String template, String plotSummary, String content) {
        String prompt = template
                .replace(PROP_PLOT_SUMMARY_PLACEHOLDER, plotSummary)
                .replace(PLOT_CONTENT_PLACEHOLDER, content)
                .replace(PROP_CONTENT_PLACEHOLDER, content);
        if (!template.contains(PROP_CONTENT_PLACEHOLDER)
                && !template.contains(PLOT_CONTENT_PLACEHOLDER)) {
            prompt = prompt + "\n\n分镜脚本节选：\n" + content;
        }
        return prompt;
    }

    /**
     * 解析模型返回的预设 JSON 数组；兼容 markdown 代码块与对象包装。
     */
    private List<PresetItem> parseGeneratedItems(String raw, PresetType type, String errorPrefix) {
        String cleaned = cleanMarkdownCodeBlock(raw);
        if (cleaned.isEmpty()) {
            return Collections.emptyList();
        }
        String json = cleaned;
        int start = cleaned.indexOf('[');
        int end = cleaned.lastIndexOf(']');
        if (start >= 0 && end > start) {
            json = cleaned.substring(start, end + 1);
        } else {
            int objStart = cleaned.indexOf('{');
            int objEnd = cleaned.lastIndexOf('}');
            if (objStart >= 0 && objEnd > objStart) {
                json = cleaned.substring(objStart, objEnd + 1);
            }
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(errorPrefix + ": 模型返回内容不是有效 JSON");
        }
        if (root == null) {
            return Collections.emptyList();
        }

        List<PresetItem> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (root.isArray()) {
            collectGeneratedArray(root, items, seen, type);
        } else if (root.isObject()) {
            JsonNode arrayNode = root.has("items") ? root.get("items")
                    : root.has("characters") ? root.get("characters")
                    : root.has("scenes") ? root.get("scenes") : null;
            if (arrayNode != null && arrayNode.isArray()) {
                collectGeneratedArray(arrayNode, items, seen, type);
            } else {
                // 兼容 {"名称": "描述"} 形式的返回
                Iterator<Map.Entry<String, JsonNode>> fields = root.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> entry = fields.next();
                    if (entry.getValue().isTextual()) {
                        addGeneratedItem(items, seen, entry.getKey(), entry.getValue().asText(), type);
                    }
                }
            }
        }
        return items;
    }

    private void collectGeneratedArray(JsonNode arrayNode, List<PresetItem> items,
                                       Set<String> seen, PresetType type) {
        for (JsonNode node : arrayNode) {
            if (!node.isObject()) {
                continue;
            }
            String name = textValue(node, "name");
            String content = textValue(node, "content");
            if (content.isEmpty()) {
                content = textValue(node, "description");
            }
            addGeneratedItem(items, seen, name, content, type);
        }
    }

    private void addGeneratedItem(List<PresetItem> items, Set<String> seen,
                                  String name, String content, PresetType type) {
        String trimmedName = name == null ? "" : name.trim();
        String trimmedContent = content == null ? "" : content.trim();
        if (trimmedName.isEmpty() || trimmedContent.isEmpty()) {
            return;
        }
        String key = trimmedName + "\u0000" + trimmedContent;
        if (!seen.add(key)) {
            return;
        }
        items.add(new PresetItem(trimmedName, trimmedContent, type, null));
    }

    private String textValue(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : "";
    }

    private String cleanMarkdownCodeBlock(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.trim();
        if (cleaned.startsWith("```")) {
            int firstNewline = cleaned.indexOf('\n');
            if (firstNewline >= 0) {
                cleaned = cleaned.substring(firstNewline + 1);
            } else {
                cleaned = cleaned.substring(3);
            }
            cleaned = cleaned.trim();
            if (cleaned.endsWith("```")) {
                cleaned = cleaned.substring(0, cleaned.length() - 3).trim();
            }
        }
        return cleaned.trim();
    }

    private static String loadPromptTemplate(String resourcePath) {
        try (InputStream in = PresetService.class.getClassLoader()
                .getResourceAsStream(resourcePath)) {
            if (in == null) {
                return "";
            }
            return StreamUtils.copyToString(in, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * 解析提示词模板：如果指定了 templateId，则从数据库加载；否则使用默认模板。
     */
    private String resolvePromptTemplate(Long templateId, String defaultTemplate) {
        if (templateId == null) {
            return defaultTemplate;
        }
        return promptRepository.findById(templateId)
                .map(Prompt::getContent)
                .filter(c -> c != null && !c.trim().isEmpty())
                .orElse(defaultTemplate);
    }
}
