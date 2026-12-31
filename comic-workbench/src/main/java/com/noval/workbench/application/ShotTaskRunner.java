package com.noval.workbench.application;

import com.noval.gateway.application.ChatService;
import com.noval.gateway.application.ImageComposeService;
import com.noval.gateway.application.ImageGenService;
import com.noval.gateway.domain.model.Capability;
import com.noval.gateway.domain.model.ChatCommand;
import com.noval.gateway.domain.model.ChatResult;
import com.noval.gateway.domain.model.ImageComposeCommand;
import com.noval.gateway.domain.model.ImageEditCommand;
import com.noval.gateway.domain.model.ImageGenResult;
import com.noval.workbench.domain.model.ArtStyle;
import com.noval.workbench.domain.model.ComicSetting;
import com.noval.workbench.domain.model.Preset;
import com.noval.workbench.domain.model.PresetHighlight;
import com.noval.workbench.domain.model.PresetReference;
import com.noval.workbench.domain.model.Prompt;
import com.noval.workbench.domain.model.Shot;
import com.noval.workbench.domain.model.ShotState;
import com.noval.workbench.domain.repository.ArtStyleRepository;
import com.noval.workbench.domain.repository.ComicSettingRepository;
import com.noval.workbench.domain.repository.PresetRepository;
import com.noval.workbench.domain.repository.PromptRepository;
import com.noval.workbench.domain.repository.ShotRepository;
import com.noval.workbench.infrastructure.storage.LocalImageStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 后台执行分镜批量推理 / 生图任务。
 *
 * 网络调用期间不持有数据库连接或事务；状态变更通过 ShotRepository 的条件更新完成。
 */
@Component
public class ShotTaskRunner {

    private static final Logger log = LoggerFactory.getLogger(ShotTaskRunner.class);
    private static final int MAX_ERROR_LENGTH = 500;

    private final ShotRepository shotRepository;
    private final ComicSettingRepository comicSettingRepository;
    private final PresetRepository presetRepository;
    private final PromptRepository promptRepository;
    private final ArtStyleRepository artStyleRepository;
    private final ChatService chatService;
    private final ImageGenService imageGenService;
    private final ImageComposeService imageComposeService;
    private final GatewayModelCatalogService modelCatalogService;
    private final LocalImageStorage localImageStorage;
    private final InferencePromptTemplateService inferencePromptTemplateService;
    private final int inferenceMaxTokens;
    private final ExecutorService executor;

    public ShotTaskRunner(ShotRepository shotRepository,
                          ComicSettingRepository comicSettingRepository,
                          PresetRepository presetRepository,
                          PromptRepository promptRepository,
                          ArtStyleRepository artStyleRepository,
                          ChatService chatService,
                          ImageGenService imageGenService,
                          ImageComposeService imageComposeService,
                          GatewayModelCatalogService modelCatalogService,
                          LocalImageStorage localImageStorage,
                          InferencePromptTemplateService inferencePromptTemplateService,
                          @Value("${workbench.shot.inference-max-tokens:16384}") int inferenceMaxTokens,
                          @Value("${workbench.shot.concurrency:2}") int concurrency) {
        this.shotRepository = shotRepository;
        this.comicSettingRepository = comicSettingRepository;
        this.presetRepository = presetRepository;
        this.promptRepository = promptRepository;
        this.artStyleRepository = artStyleRepository;
        this.chatService = chatService;
        this.imageGenService = imageGenService;
        this.imageComposeService = imageComposeService;
        this.modelCatalogService = modelCatalogService;
        this.localImageStorage = localImageStorage;
        this.inferencePromptTemplateService = inferencePromptTemplateService;
        this.inferenceMaxTokens = inferenceMaxTokens > 0 ? inferenceMaxTokens : 16384;

        int poolSize = concurrency > 0 ? concurrency : 2;
        final AtomicInteger threadSeq = new AtomicInteger(1);
        this.executor = Executors.newFixedThreadPool(poolSize, new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "shot-ai-" + threadSeq.getAndIncrement());
                t.setDaemon(false);
                return t;
            }
        });
        log.info("分镜后台任务线程池初始化完成，并发数: {}", poolSize);
    }

    public void submitInference(Long shotId, String modelId, Long templateId) {
        try {
            executor.submit(() -> runInference(shotId, modelId, templateId));
        } catch (RuntimeException e) {
            log.error("提交推理任务失败: shotId={}", shotId, e);
            shotRepository.markFailed(shotId, ShotState.INFERRING, truncate("提交任务失败: " + describeError(e)));
        }
    }

    public void submitGeneration(Long shotId, String modelId) {
        try {
            executor.submit(() -> runGeneration(shotId, modelId));
        } catch (RuntimeException e) {
            log.error("提交生图任务失败: shotId={}", shotId, e);
            shotRepository.markFailed(shotId, ShotState.GENERATING, truncate("提交任务失败: " + describeError(e)));
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    // ==================== 推理 ====================

    private void runInference(Long shotId, String modelId, Long templateId) {
        try {
            Optional<Shot> shotOpt = shotRepository.findById(shotId);
            if (!shotOpt.isPresent()) {
                return;
            }
            Shot shot = shotOpt.get();
            if (shot.getState() != ShotState.INFERRING) {
                return;
            }
            String originalText = shot.getOriginalText() == null ? "" : shot.getOriginalText().trim();
            if (originalText.isEmpty()) {
                throw new IllegalStateException("分镜原文为空，无法推理");
            }

            Preset preset = presetRepository.findByNovelId(shot.getNovelId()).orElse(null);
            Prompt template = inferencePromptTemplateService.resolve(shot.getNovelId(), templateId);
            List<Shot> allShots = shotRepository.findByNovelId(shot.getNovelId());
            InferencePromptTemplateService.RenderedPrompt renderedPrompt =
                    inferencePromptTemplateService.render(template, preset, allShots, shot);
            ChatCommand command = ChatCommand.builder()
                    .model(modelId)
                    .messages(java.util.Arrays.asList(
                            ChatCommand.Message.ofText("system", renderedPrompt.getSystemPrompt()),
                            ChatCommand.Message.ofText("user", renderedPrompt.getUserPrompt())
                    ))
                    .temperature(0.7)
                    .maxTokens(inferenceMaxTokens)
                    .stream(false)
                    .build();

            ChatResult result = chatService.chat(command);
            if (result == null) {
                throw new IllegalStateException("推理服务未返回结果");
            }
            if (!result.isSuccess()) {
                throw new IllegalStateException(result.getError() != null
                        ? result.getError() : "推理服务返回错误");
            }
            if ("length".equalsIgnoreCase(result.getFinishReason())) {
                throw new IllegalStateException("模型输出达到上限被截断（finish_reason=length，当前上限 "
                        + inferenceMaxTokens + " tokens），请调大 workbench.shot.inference-max-tokens 或简化模板");
            }
            String cleaned = cleanMarkdownCodeBlock(result.getContent());
            if (cleaned.isEmpty()) {
                throw new IllegalStateException("模型未返回有效的画面描述词");
            }
            List<PresetHighlight> highlights = shot.getPresetHighlights();
            boolean highlightsManual = shot.isPresetHighlightsManual();
            if (!highlightsManual) {
                // 未手动编辑过高亮的分镜：按最新推理词与预设名称重新自动匹配
                highlights = PresetHighlightSupport.matchPresetHighlights(preset, cleaned);
            }
            int updated = shotRepository.completeInference(shotId, cleaned, highlights, highlightsManual);
            if (updated == 0) {
                log.info("推理完成但分镜状态已变化，跳过写回: shotId={}", shotId);
            }
        } catch (Throwable t) {
            log.warn("分镜推理失败: shotId={}, error={}", shotId, describeError(t));
            markFailedSafely(shotId, ShotState.INFERRING, t);
        }
    }

    // ==================== 生图 ====================

    private void runGeneration(Long shotId, String modelId) {
        try {
            Optional<Shot> shotOpt = shotRepository.findById(shotId);
            if (!shotOpt.isPresent()) {
                return;
            }
            Shot shot = shotOpt.get();
            if (shot.getState() != ShotState.GENERATING) {
                return;
            }
            String shotPrompt = shot.getPromptText() == null ? "" : shot.getPromptText().trim();
            if (shotPrompt.isEmpty()) {
                throw new IllegalStateException("图片描述词为空，无法生图");
            }
            String previousMainImage = shot.getMainImageUrl() == null ? "" : shot.getMainImageUrl().trim();
            List<String> previousAltImages = shot.getAltImageUrls() == null
                    ? new ArrayList<String>() : shot.getAltImageUrls();

            ComicSetting setting = comicSettingRepository.findByNovelId(shot.getNovelId()).orElse(null);
            if (setting == null) {
                throw new IllegalStateException("未找到漫画设置，请先保存漫画设置");
            }

            String prefixContent = resolvePromptContent(setting.getPrefixPrompt());
            String suffixContent = resolvePromptContent(setting.getSuffixPrompt());
            String styleDescription = resolveArtStyleDescription(setting.getArtStyleId());
            String prompt = joinNonBlank("\n", prefixContent, shotPrompt, styleDescription, suffixContent);
            if (prompt.isEmpty()) {
                throw new IllegalStateException("生图提示词为空，无法生图");
            }
            String aspectRatio = setting.getAspectRatio() == null || setting.getAspectRatio().trim().isEmpty()
                    ? "9:16" : setting.getAspectRatio().trim();

            Preset preset = presetRepository.findByNovelId(shot.getNovelId()).orElse(null);
            List<PresetHighlight> effectiveHighlights = shot.getPresetHighlights();
            if (effectiveHighlights == null || effectiveHighlights.isEmpty()) {
                effectiveHighlights = PresetHighlightSupport.matchPresetHighlights(preset, shotPrompt);
            }
            List<PresetReference> references = PresetHighlightSupport.resolveReferences(
                    preset, effectiveHighlights);
            if (references.isEmpty()) {
                throw new IllegalStateException("该分镜没有可用垫图：请先高亮角色/场景/道具并上传预设主图");
            }
            List<String> referenceUrls = new ArrayList<>();
            for (PresetReference reference : references) {
                referenceUrls.add(reference.getImageUrl());
            }
            // 多张垫图时自动在提示词前加“第几张图是什么 + 保持外观一致”的说明
            String referencePromptBlock = PresetHighlightSupport.buildReferencePromptBlock(references);
            String finalPrompt = joinNonBlank("\n", referencePromptBlock, prompt);

            String size = mapAspectRatioToSize(aspectRatio);
            ImageGenResult result;
            if (modelCatalogService.supportsCapability(modelId, Capability.IMAGE_EDIT)) {
                // 优先走 apikl /v1/images/edits 图生图（multipart image[] 多张参考图）
                log.info("分镜生图使用垫图（IMAGE_EDIT）: shotId={}, model={}, imageCount={}",
                        shotId, modelId, referenceUrls.size());
                ImageEditCommand editCommand = ImageEditCommand.builder()
                        .model(modelId)
                        .prompt(finalPrompt)
                        .images(referenceUrls)
                        .n(1)
                        .size(size)
                        .build();
                result = imageGenService.edit(editCommand);
            } else if (modelCatalogService.supportsCapability(modelId, Capability.IMAGE_COMPOSE)) {
                // 兼容 LK888 的 IMAGE_COMPOSE 垫图路由
                log.info("分镜生图使用垫图（IMAGE_COMPOSE）: shotId={}, model={}, imageCount={}",
                        shotId, modelId, referenceUrls.size());
                ImageComposeCommand composeCommand = ImageComposeCommand.builder()
                        .model(modelId)
                        .prompt(finalPrompt)
                        .imageUrls(referenceUrls)
                        .aspectRatio(aspectRatio)
                        .resolution("1K")
                        .build();
                result = imageComposeService.compose(composeCommand);
            } else {
                throw new IllegalStateException("当前图片模型不支持垫图图生图，请到漫画设置更换支持图生图的模型");
            }
            if (result == null) {
                throw new IllegalStateException("生图服务未返回结果");
            }
            if (!result.isSuccess()) {
                throw new IllegalStateException(result.getError() != null
                        ? result.getError() : "生图服务返回错误");
            }

            List<String> urls = collectImageUrls(result);
            if (urls.isEmpty()) {
                throw new IllegalStateException("生图服务未返回图片");
            }
            // 再次抽卡：保留原主图不变，新图去重后追加到备选图；首次生图仍以返回首图为主图
            List<String> mergedAltImages = new ArrayList<>();
            for (String oldUrl : previousAltImages) {
                if (oldUrl != null && !oldUrl.trim().isEmpty()) {
                    String trimmed = oldUrl.trim();
                    if (!mergedAltImages.contains(trimmed)) {
                        mergedAltImages.add(trimmed);
                    }
                }
            }
            for (String newUrl : urls) {
                if (newUrl != null && !newUrl.trim().isEmpty()) {
                    String trimmed = newUrl.trim();
                    if (!mergedAltImages.contains(trimmed)) {
                        mergedAltImages.add(trimmed);
                    }
                }
            }
            String finalMainImage = previousMainImage.isEmpty() ? urls.get(0) : previousMainImage;
            int updated = shotRepository.completeGeneration(shotId, finalMainImage, mergedAltImages);
            if (updated == 0) {
                log.info("生图完成但分镜状态已变化，跳过写回: shotId={}", shotId);
            }
        } catch (Throwable t) {
            log.warn("分镜生图失败: shotId={}, error={}", shotId, describeError(t));
            markGenerationFailedSafely(shotId, t);
        }
    }

    private List<String> collectImageUrls(ImageGenResult result) {
        List<String> urls = new ArrayList<>();
        for (String url : result.getUrls()) {
            if (url != null && !url.trim().isEmpty()) {
                urls.add(localizeImageUrl(url.trim()));
            }
        }
        if (urls.isEmpty()) {
            for (String base64 : result.getBase64Data()) {
                if (base64 != null && !base64.trim().isEmpty()) {
                    urls.add(localImageStorage.saveBase64Png(base64));
                }
            }
        }
        return urls;
    }

    /**
     * 将生图服务返回的远程图片本地化备份到磁盘；下载失败时回退保留原云链接，避免整次生图丢失结果。
     */
    private String localizeImageUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return url;
        }
        String trimmed = url.trim();
        if (trimmed.startsWith("/uploads/")) {
            return trimmed;
        }
        if (trimmed.startsWith("data:")) {
            try {
                return localImageStorage.saveBase64Png(trimmed);
            } catch (Exception e) {
                log.warn("生图 data 图片本地保存失败，保留原地址: error={}", e.getMessage());
                return trimmed;
            }
        }
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            try {
                String localUrl = localImageStorage.saveRemoteImage(trimmed);
                log.info("生图图片已本地备份: {} -> {}", trimmed, localUrl);
                return localUrl;
            } catch (Exception e) {
                log.warn("生图图片本地备份失败，回退云链接: url={}, error={}", trimmed, e.getMessage());
                return trimmed;
            }
        }
        return trimmed;
    }

    private String resolvePromptContent(String promptId) {
        Long id = parseLongId(promptId);
        if (id == null) {
            return "";
        }
        Optional<Prompt> prompt = promptRepository.findById(id);
        if (!prompt.isPresent() || prompt.get().getContent() == null) {
            return "";
        }
        return prompt.get().getContent().trim();
    }

    private String resolveArtStyleDescription(String artStyleId) {
        Long id = parseLongId(artStyleId);
        if (id == null) {
            return "";
        }
        Optional<ArtStyle> style = artStyleRepository.findById(id);
        if (!style.isPresent() || style.get().getDescription() == null) {
            return "";
        }
        return style.get().getDescription().trim();
    }

    private Long parseLongId(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 宽高比映射到 gateway ImageGenCommand.size（LK888 Provider 会再由 size 推导 aspect_ratio）。
     */
    static String mapAspectRatioToSize(String aspectRatio) {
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

    // ==================== 工具 ====================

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

    private String joinNonBlank(String separator, String... parts) {
        List<String> nonBlank = new ArrayList<>();
        if (parts != null) {
            for (String part : parts) {
                if (part != null && !part.trim().isEmpty()) {
                    nonBlank.add(part.trim());
                }
            }
        }
        return String.join(separator, nonBlank);
    }

    private void markGenerationFailedSafely(Long shotId, Throwable t) {
        try {
            shotRepository.markGenerationFailed(shotId, truncate(describeError(t)));
        } catch (Exception e) {
            log.error("生图失败状态写回异常: shotId={}", shotId, e);
        }
    }

    private void markFailedSafely(Long shotId, ShotState fromState, Throwable t) {
        try {
            shotRepository.markFailed(shotId, fromState, truncate(describeError(t)));
        } catch (Exception e) {
            log.error("写入分镜失败状态异常: shotId={}", shotId, e);
        }
    }

    private String describeError(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String message = t.getMessage();
        if (message == null || message.trim().isEmpty()) {
            message = t.getClass().getSimpleName();
        }
        return message.trim();
    }

    private String truncate(String message) {
        if (message == null) {
            return null;
        }
        if (message.length() <= MAX_ERROR_LENGTH) {
            return message;
        }
        return message.substring(0, MAX_ERROR_LENGTH - 3) + "...";
    }
}
