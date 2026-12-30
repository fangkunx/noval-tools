package com.noval.workbench.application;

import com.noval.gateway.domain.model.Capability;
import com.noval.workbench.domain.model.ComicSetting;
import com.noval.workbench.domain.model.Novel;
import com.noval.workbench.domain.model.Preset;
import com.noval.workbench.domain.model.PresetHighlight;
import com.noval.workbench.domain.model.Shot;
import com.noval.workbench.domain.model.ShotState;
import com.noval.workbench.domain.repository.ComicSettingRepository;
import com.noval.workbench.domain.repository.NovelRepository;
import com.noval.workbench.domain.repository.PresetRepository;
import com.noval.workbench.domain.repository.ShotRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 分镜应用服务
 */
@Service
public class ShotService {

    private final ShotRepository shotRepository;
    private final NovelRepository novelRepository;
    private final PresetRepository presetRepository;
    private final ComicSettingRepository comicSettingRepository;
    private final GatewayModelCatalogService modelCatalogService;
    private final ShotTaskRunner shotTaskRunner;

    /** 匹配行首的序号，如 "1."、"1)"、"【1】"、"第1章"、"001 " 等 */
    private static final Pattern LEADING_NUMBER = Pattern.compile(
            "^\\s*(?:第[\\d一二三四五六七八九十百千]+[章节回幕篇话部]|" +
            "\\d{1,4}\\s*[.)、：:）\\]]\\s*|" +
            "【\\d+】\\s*|" +
            "\\[\\d+\\]\\s*|" +
            "\\d{1,4}\\s+)"
    );

    public ShotService(ShotRepository shotRepository,
                       NovelRepository novelRepository,
                       PresetRepository presetRepository,
                       ComicSettingRepository comicSettingRepository,
                       GatewayModelCatalogService modelCatalogService,
                       ShotTaskRunner shotTaskRunner) {
        this.shotRepository = shotRepository;
        this.novelRepository = novelRepository;
        this.presetRepository = presetRepository;
        this.comicSettingRepository = comicSettingRepository;
        this.modelCatalogService = modelCatalogService;
        this.shotTaskRunner = shotTaskRunner;
    }

    public List<Shot> listByNovelId(Long novelId) {
        return shotRepository.findByNovelId(novelId);
    }

    public List<Shot> listByNovelIdPaged(Long novelId, int page, int size) {
        if (size <= 0) {
            // size <= 0 表示查询全部
            return shotRepository.findByNovelId(novelId);
        }
        int offset = (page - 1) * size;
        return shotRepository.findByNovelIdPaged(novelId, offset, size);
    }

    public int countByNovelId(Long novelId) {
        return shotRepository.countByNovelId(novelId);
    }

    public Optional<Shot> getById(Long id) {
        return shotRepository.findById(id);
    }

    public Shot create(Shot shot) {
        return shotRepository.save(shot);
    }

    public Shot update(Long id, Shot shot) {
        return shotRepository.save(Shot.builder()
                .id(id)
                .novelId(shot.getNovelId())
                .sequence(shot.getSequence())
                .originalText(shot.getOriginalText())
                .sceneDescription(shot.getSceneDescription())
                .promptText(shot.getPromptText())
                .mainImageUrl(shot.getMainImageUrl())
                .altImageUrls(shot.getAltImageUrls())
                .tags(shot.getTags())
                .presetHighlights(shot.getPresetHighlights())
                .presetHighlightsManual(shot.isPresetHighlightsManual())
                .state(shot.getState())
                .errorMessage(shot.getErrorMessage())
                .build());
    }

    public void delete(Long id) {
        shotRepository.deleteById(id);
    }

    /**
     * 选择主图（从备选图中选择）
     */
    public Shot selectMainImage(Long shotId, String imageUrl) {
        Optional<Shot> opt = shotRepository.findById(shotId);
        if (!opt.isPresent()) {
            throw new IllegalArgumentException("分镜不存在: " + shotId);
        }
        Shot shot = opt.get();
        // 将选中的图片设为主图
        return shotRepository.save(Shot.builder()
                .id(shot.getId())
                .novelId(shot.getNovelId())
                .sequence(shot.getSequence())
                .originalText(shot.getOriginalText())
                .sceneDescription(shot.getSceneDescription())
                .promptText(shot.getPromptText())
                .mainImageUrl(imageUrl)
                .altImageUrls(shot.getAltImageUrls())
                .tags(shot.getTags())
                .presetHighlights(shot.getPresetHighlights())
                .presetHighlightsManual(shot.isPresetHighlightsManual())
                .state(shot.getState())
                .errorMessage(shot.getErrorMessage())
                .build());
    }

    /**
     * 手动更新分镜的预设高亮（点击名称徽章），并记为手动编辑，后续自动匹配不再覆盖。
     */
    public Shot setPresetHighlights(Long shotId, List<PresetHighlight> highlights) {
        Optional<Shot> opt = shotRepository.findById(shotId);
        if (!opt.isPresent()) {
            throw new IllegalArgumentException("分镜不存在: " + shotId);
        }
        List<PresetHighlight> sanitized = PresetHighlightSupport.sanitize(highlights);
        shotRepository.updatePresetHighlights(shotId, sanitized, true);
        return shotRepository.findById(shotId).orElse(opt.get());
    }

    /**
     * 提交批量推理：先校验漫画设置中的文本模型，再原子抢占非进行中的分镜（支持对已推理/已生图分镜二次推理）并异步执行。
     *
     * @return 本次成功提交的分镜数量
     */
    public int batchInfer(Long novelId, String scope, int page, int size) {
        ComicSetting setting = comicSettingRepository.findByNovelId(novelId).orElse(null);
        String modelId = setting != null ? setting.getTextModelId() : null;
        modelCatalogService.requireChatModel(modelId);
        String resolvedModelId = modelId.trim();

        List<Shot> shots = listByScope(novelId, scope, page, size);
        int submitted = 0;
        for (Shot shot : shots) {
            if (!canStartInference(shot.getState())) {
                continue;
            }
            if (shotRepository.claimForInference(shot.getId()) > 0) {
                shotTaskRunner.submitInference(shot.getId(), resolvedModelId);
                submitted++;
            }
        }
        return submitted;
    }

    /**
     * 可提交推理的状态：PENDING / FAILED 首次或失败重试，INFERRED / GENERATED 支持二次推理；
     * INFERRING / GENERATING 进行中不可重复提交。
     */
    private boolean canStartInference(ShotState state) {
        return state == ShotState.PENDING
                || state == ShotState.FAILED
                || state == ShotState.INFERRED
                || state == ShotState.GENERATED;
    }

    /**
     * 提交批量生图：先校验漫画设置中的图片模型，再原子抢占 INFERRED/FAILED 且 promptText 非空的分镜并异步执行。
     */
    public BatchSubmitResult batchGenerate(Long novelId, String scope, int page, int size) {
        ComicSetting setting = comicSettingRepository.findByNovelId(novelId).orElse(null);
        String modelId = setting != null ? setting.getImageModelId() : null;
        modelCatalogService.requireImageModel(modelId);
        String resolvedModelId = modelId.trim();

        List<Shot> shots = listByScope(novelId, scope, page, size);
        List<Shot> submittedShots = new ArrayList<>();
        for (Shot shot : shots) {
            if (shot.getState() != ShotState.INFERRED && shot.getState() != ShotState.FAILED) {
                continue;
            }
            String promptText = shot.getPromptText();
            if (promptText == null || promptText.trim().isEmpty()) {
                continue;
            }
            if (shotRepository.claimForGeneration(shot.getId()) > 0) {
                shotTaskRunner.submitGeneration(shot.getId(), resolvedModelId);
                submittedShots.add(shot);
            }
        }
        Preset preset = presetRepository.findByNovelId(novelId).orElse(null);
        List<String> warnings = collectGenerationWarnings(preset, submittedShots, resolvedModelId);
        return new BatchSubmitResult(submittedShots.size(), warnings);
    }

    /**
     * 提交单个分镜推理：校验漫画设置中的文本模型，原子抢占该分镜后异步执行。
     *
     * @return 成功提交返回 1，当前状态不可提交返回 0
     */
    public int inferSingle(Long shotId) {
        Optional<Shot> opt = shotRepository.findById(shotId);
        if (!opt.isPresent()) {
            throw new IllegalArgumentException("分镜不存在: " + shotId);
        }
        Shot shot = opt.get();
        ComicSetting setting = comicSettingRepository.findByNovelId(shot.getNovelId()).orElse(null);
        String modelId = setting != null ? setting.getTextModelId() : null;
        modelCatalogService.requireChatModel(modelId);
        if (shotRepository.claimForInference(shotId) > 0) {
            shotTaskRunner.submitInference(shotId, modelId.trim());
            return 1;
        }
        return 0;
    }

    /**
     * 提交单个分镜生图：校验漫画设置中的图片模型，原子抢占该分镜后异步执行。
     */
    public BatchSubmitResult generateSingle(Long shotId) {
        Optional<Shot> opt = shotRepository.findById(shotId);
        if (!opt.isPresent()) {
            throw new IllegalArgumentException("分镜不存在: " + shotId);
        }
        Shot shot = opt.get();
        ComicSetting setting = comicSettingRepository.findByNovelId(shot.getNovelId()).orElse(null);
        String modelId = setting != null ? setting.getImageModelId() : null;
        modelCatalogService.requireImageModel(modelId);
        String resolvedModelId = modelId.trim();
        String promptText = shot.getPromptText();
        if (promptText == null || promptText.trim().isEmpty()) {
            throw new IllegalArgumentException("该分镜尚未生成图片描述词，请先推理");
        }
        if (shotRepository.claimForGeneration(shotId) > 0) {
            shotTaskRunner.submitGeneration(shotId, resolvedModelId);
            Preset preset = presetRepository.findByNovelId(shot.getNovelId()).orElse(null);
            List<String> warnings = collectGenerationWarnings(
                    preset, Collections.singletonList(shot), resolvedModelId);
            return new BatchSubmitResult(1, warnings);
        }
        return new BatchSubmitResult(0, Collections.<String>emptyList());
    }

    private List<String> collectGenerationWarnings(Preset preset, List<Shot> shots, String modelId) {
        Set<String> warnings = new LinkedHashSet<>();
        if (shots == null || shots.isEmpty()) {
            return new ArrayList<>();
        }
        boolean hasReferenceUrl = false;
        boolean hasMissingImage = false;
        for (Shot shot : shots) {
            List<PresetHighlight> highlights = shot.getPresetHighlights();
            if (highlights == null || highlights.isEmpty()) {
                continue;
            }
            List<String> urls = PresetHighlightSupport.resolvePublicImageUrls(preset, highlights);
            if (urls.isEmpty()) {
                hasMissingImage = true;
            } else {
                hasReferenceUrl = true;
            }
        }
        if (hasMissingImage) {
            warnings.add("部分高亮项无公网图片，已跳过垫图，可先点「一键链接」上传主图");
        }
        if (hasReferenceUrl && !modelCatalogService.supportsCapability(modelId, Capability.IMAGE_COMPOSE)) {
            warnings.add("当前图片模型不支持垫图，已按普通生图处理");
        }
        return new ArrayList<>(warnings);
    }

    private List<Shot> listByScope(Long novelId, String scope, int page, int size) {
        if ("page".equals(scope) && size > 0) {
            int offset = (page - 1) * size;
            if (offset < 0) {
                offset = 0;
            }
            return shotRepository.findByNovelIdPaged(novelId, offset, size);
        }
        return shotRepository.findByNovelId(novelId);
    }

    /**
     * 从小说内容按行导入分镜（一行一个分镜）
     * 自动清理行首序号，空行跳过
     */
    public List<Shot> importFromNovel(Long novelId) {
        Optional<Novel> novelOpt = novelRepository.findById(novelId);
        if (!novelOpt.isPresent()) {
            throw new IllegalArgumentException("小说不存在: " + novelId);
        }
        Novel novel = novelOpt.get();
        String content = novel.getContent();
        if (content == null || content.trim().isEmpty()) {
            return new ArrayList<>();
        }

        // 先删除该小说已有的分镜，再重新导入
        List<Shot> existing = shotRepository.findByNovelId(novelId);
        for (Shot s : existing) {
            shotRepository.deleteById(s.getId());
        }

        String[] lines = content.split("\\r?\\n");
        List<Shot> created = new ArrayList<>();
        int seq = 0;
        for (String line : lines) {
            String text = cleanLeadingNumber(line);
            if (text.trim().isEmpty()) {
                continue;
            }
            seq++;
            Shot shot = Shot.builder()
                    .novelId(novelId)
                    .sequence(seq)
                    .originalText(text.trim())
                    .sceneDescription("")
                    .promptText("")
                    .mainImageUrl(null)
                    .altImageUrls(new ArrayList<>())
                    .tags(new ArrayList<>())
                    .state(ShotState.PENDING)
                    .build();
            created.add(shotRepository.save(shot));
        }
        return created;
    }

    /**
     * 清理行首序号（支持 "1." "1)" "第1章" "【1】" "[1]" "001 " 等格式）
     */
    public static String cleanLeadingNumber(String line) {
        if (line == null) return "";
        return LEADING_NUMBER.matcher(line).replaceFirst("").trim();
    }
}
