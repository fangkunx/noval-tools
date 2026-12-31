package com.noval.workbench.application;

import com.noval.gateway.domain.model.Capability;
import com.noval.workbench.domain.model.ComicSetting;
import com.noval.workbench.domain.model.InsertPosition;
import com.noval.workbench.domain.model.Novel;
import com.noval.workbench.domain.model.Preset;
import com.noval.workbench.domain.model.PresetHighlight;
import com.noval.workbench.domain.model.PresetReference;
import com.noval.workbench.domain.model.Prompt;
import com.noval.workbench.domain.model.Shot;
import com.noval.workbench.domain.model.ShotState;
import com.noval.workbench.domain.repository.ComicSettingRepository;
import com.noval.workbench.domain.repository.NovelRepository;
import com.noval.workbench.domain.repository.PresetRepository;
import com.noval.workbench.domain.repository.ShotRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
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
    private final InferencePromptTemplateService inferencePromptTemplateService;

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
                       ShotTaskRunner shotTaskRunner,
                       InferencePromptTemplateService inferencePromptTemplateService) {
        this.shotRepository = shotRepository;
        this.novelRepository = novelRepository;
        this.presetRepository = presetRepository;
        this.comicSettingRepository = comicSettingRepository;
        this.modelCatalogService = modelCatalogService;
        this.shotTaskRunner = shotTaskRunner;
        this.inferencePromptTemplateService = inferencePromptTemplateService;
    }

    public List<Shot> listByNovelId(Long novelId) {
        return enrichHighlights(novelId, shotRepository.findByNovelId(novelId));
    }

    public List<Shot> listByNovelIdPaged(Long novelId, int page, int size) {
        if (size <= 0) {
            // size <= 0 表示查询全部
            return listByNovelId(novelId);
        }
        int offset = (page - 1) * size;
        return enrichHighlights(novelId, shotRepository.findByNovelIdPaged(novelId, offset, size));
    }

    public int countByNovelId(Long novelId) {
        return shotRepository.countByNovelId(novelId);
    }

    public Optional<Shot> getById(Long id) {
        Optional<Shot> opt = shotRepository.findById(id);
        if (!opt.isPresent()) {
            return opt;
        }
        Shot shot = opt.get();
        if (!needsHighlightEnrich(shot)) {
            return opt;
        }
        Preset preset = presetRepository.findByNovelId(shot.getNovelId()).orElse(null);
        List<PresetHighlight> matched = PresetHighlightSupport.matchPresetHighlights(preset, shot.getPromptText());
        if (matched.isEmpty()) {
            return opt;
        }
        return Optional.of(copyWithHighlights(shot, matched));
    }

    /**
     * 历史数据兼容：已有推理词但尚未保存过高亮的分镜，读取时按当前预设即时匹配高亮，
     * 保证进入界面即可高亮并参与后续生图垫图。
     */
    private List<Shot> enrichHighlights(Long novelId, List<Shot> shots) {
        if (shots == null || shots.isEmpty()) {
            return shots;
        }
        Preset preset = null;
        boolean presetLoaded = false;
        List<Shot> enriched = null;
        for (int i = 0; i < shots.size(); i++) {
            Shot shot = shots.get(i);
            if (!needsHighlightEnrich(shot)) {
                continue;
            }
            if (!presetLoaded) {
                preset = presetRepository.findByNovelId(novelId).orElse(null);
                presetLoaded = true;
            }
            if (preset == null) {
                break;
            }
            List<PresetHighlight> matched = PresetHighlightSupport.matchPresetHighlights(preset, shot.getPromptText());
            if (matched.isEmpty()) {
                continue;
            }
            if (enriched == null) {
                enriched = new ArrayList<>(shots);
            }
            enriched.set(i, copyWithHighlights(shot, matched));
        }
        return enriched != null ? enriched : shots;
    }

    private boolean needsHighlightEnrich(Shot shot) {
        if (shot == null) {
            return false;
        }
        List<PresetHighlight> stored = shot.getPresetHighlights();
        if (stored != null && !stored.isEmpty()) {
            return false;
        }
        String promptText = shot.getPromptText();
        return promptText != null && !promptText.trim().isEmpty();
    }

    private Shot copyWithHighlights(Shot shot, List<PresetHighlight> highlights) {
        return Shot.builder()
                .id(shot.getId())
                .novelId(shot.getNovelId())
                .sequence(shot.getSequence())
                .originalText(shot.getOriginalText())
                .sceneDescription(shot.getSceneDescription())
                .promptText(shot.getPromptText())
                .mainImageUrl(shot.getMainImageUrl())
                .altImageUrls(shot.getAltImageUrls())
                .tags(shot.getTags())
                .presetHighlights(highlights)
                .presetHighlightsManual(shot.isPresetHighlightsManual())
                .state(shot.getState())
                .errorMessage(shot.getErrorMessage())
                .build();
    }

    public Shot create(Shot shot) {
        return shotRepository.save(shot);
    }

    public Shot update(Long id, Shot shot) {
        List<PresetHighlight> highlights = shot.getPresetHighlights();
        boolean highlightsManual = shot.isPresetHighlightsManual();
        if (!highlightsManual && shot.getPromptText() != null) {
            Optional<Shot> existingOpt = shotRepository.findById(id);
            boolean promptChanged = !existingOpt.isPresent()
                    || !shot.getPromptText().equals(existingOpt.get().getPromptText());
            if (promptChanged && shot.getNovelId() != null) {
                // 未手动编辑过高亮的分镜：提示词被修改后按最新文本重新自动匹配预设
                Preset preset = presetRepository.findByNovelId(shot.getNovelId()).orElse(null);
                highlights = PresetHighlightSupport.matchPresetHighlights(preset, shot.getPromptText());
            }
        }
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
                .presetHighlights(highlights)
                .presetHighlightsManual(highlightsManual)
                .state(shot.getState())
                .errorMessage(shot.getErrorMessage())
                .build());
    }

    public void delete(Long id) {
        shotRepository.deleteById(id);
    }

    /**
     * 在指定分镜的上方或下方插入一条新分镜，并将该小说全部分镜序号重排为 1..N。
     */
    @Transactional
    public Shot insert(Long anchorShotId, String positionValue, String originalText) {
        InsertPosition position = InsertPosition.fromString(positionValue);
        if (position == null) {
            throw new IllegalArgumentException("插入位置无效");
        }
        String text = originalText == null ? "" : originalText.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("画面内容不能为空");
        }
        Optional<Shot> anchorOpt = shotRepository.findById(anchorShotId);
        if (!anchorOpt.isPresent()) {
            throw new IllegalArgumentException("分镜不存在: " + anchorShotId);
        }
        Shot anchor = anchorOpt.get();
        List<Shot> shots = shotRepository.findByNovelId(anchor.getNovelId());
        int anchorIndex = -1;
        for (int i = 0; i < shots.size(); i++) {
            if (anchorShotId.equals(shots.get(i).getId())) {
                anchorIndex = i;
                break;
            }
        }
        if (anchorIndex < 0) {
            throw new IllegalArgumentException("分镜不存在: " + anchorShotId);
        }

        Shot inserted = shotRepository.save(Shot.builder()
                .novelId(anchor.getNovelId())
                .sequence(shots.size() + 1)
                .originalText(text)
                .sceneDescription("")
                .promptText("")
                .mainImageUrl(null)
                .altImageUrls(new ArrayList<>())
                .tags(new ArrayList<>())
                .presetHighlights(new ArrayList<>())
                .presetHighlightsManual(false)
                .state(ShotState.PENDING)
                .build());

        List<Shot> ordered = new ArrayList<>(shots);
        int insertIndex = position == InsertPosition.BEFORE ? anchorIndex : anchorIndex + 1;
        ordered.add(insertIndex, inserted);
        for (int i = 0; i < ordered.size(); i++) {
            int sequence = i + 1;
            Shot item = ordered.get(i);
            if (item.getSequence() != sequence) {
                shotRepository.updateSequence(item.getId(), sequence);
            }
        }
        return shotRepository.findById(inserted.getId()).orElse(inserted);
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
        return batchInfer(novelId, scope, page, size, null);
    }

    public int batchInfer(Long novelId, String scope, int page, int size, Long templateId) {
        ComicSetting setting = comicSettingRepository.findByNovelId(novelId).orElse(null);
        String modelId = setting != null ? setting.getTextModelId() : null;
        modelCatalogService.requireChatModel(modelId);
        String resolvedModelId = modelId.trim();
        Prompt template = inferencePromptTemplateService.resolve(novelId, templateId);
        Long effectiveTemplateId = template.getId();

        List<Shot> shots = listByScope(novelId, scope, page, size);
        int submitted = 0;
        for (Shot shot : shots) {
            if (!canStartInference(shot.getState())) {
                continue;
            }
            if (shotRepository.claimForInference(shot.getId()) > 0) {
                shotTaskRunner.submitInference(shot.getId(), resolvedModelId, effectiveTemplateId);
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
     * 提交批量生图：校验漫画设置中的图片模型支持垫图图生图，
     * 再原子抢占 INFERRED/FAILED、promptText 非空且有可用预设垫图的分镜并异步执行；
     * 缺少可用垫图的分镜跳过并在警告中提示数量。
     */
    public BatchSubmitResult batchGenerate(Long novelId, String scope, int page, int size) {
        ComicSetting setting = comicSettingRepository.findByNovelId(novelId).orElse(null);
        String modelId = setting != null ? setting.getImageModelId() : null;
        modelCatalogService.requireImageModel(modelId);
        String resolvedModelId = modelId.trim();
        requireReferenceModel(resolvedModelId);

        List<Shot> shots = listByScope(novelId, scope, page, size);
        Preset preset = presetRepository.findByNovelId(novelId).orElse(null);
        int submittedCount = 0;
        int skippedMissingReference = 0;
        for (Shot shot : shots) {
            if (shot.getState() != ShotState.INFERRED && shot.getState() != ShotState.FAILED) {
                continue;
            }
            String promptText = shot.getPromptText();
            if (promptText == null || promptText.trim().isEmpty()) {
                continue;
            }
            List<PresetReference> references = resolveShotReferences(preset, shot);
            if (references.isEmpty()) {
                skippedMissingReference++;
                continue;
            }
            if (shotRepository.claimForGeneration(shot.getId()) > 0) {
                shotTaskRunner.submitGeneration(shot.getId(), resolvedModelId);
                submittedCount++;
            }
        }
        List<String> warnings = new ArrayList<>();
        if (skippedMissingReference > 0) {
            warnings.add(skippedMissingReference
                    + " 个分镜缺少可用垫图，已跳过（请先高亮预设项并上传预设主图）");
        }
        return new BatchSubmitResult(submittedCount, warnings);
    }

    /**
     * 提交单个分镜推理：校验漫画设置中的文本模型，原子抢占该分镜后异步执行。
     *
     * @return 成功提交返回 1，当前状态不可提交返回 0
     */
    public int inferSingle(Long shotId) {
        return inferSingle(shotId, null);
    }

    public int inferSingle(Long shotId, Long templateId) {
        Optional<Shot> opt = shotRepository.findById(shotId);
        if (!opt.isPresent()) {
            throw new IllegalArgumentException("分镜不存在: " + shotId);
        }
        Shot shot = opt.get();
        ComicSetting setting = comicSettingRepository.findByNovelId(shot.getNovelId()).orElse(null);
        String modelId = setting != null ? setting.getTextModelId() : null;
        modelCatalogService.requireChatModel(modelId);
        Prompt template = inferencePromptTemplateService.resolve(shot.getNovelId(), templateId);
        Long effectiveTemplateId = template.getId();
        if (shotRepository.claimForInference(shotId) > 0) {
            shotTaskRunner.submitInference(shotId, modelId.trim(), effectiveTemplateId);
            return 1;
        }
        return 0;
    }

    /**
     * 提交单个分镜生图（垫图图生图）：
     * 校验图片模型支持垫图、分镜有推理词且高亮预设项存在公网主图垫图，原子抢占后异步执行。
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
        requireReferenceModel(resolvedModelId);
        String promptText = shot.getPromptText();
        if (promptText == null || promptText.trim().isEmpty()) {
            throw new IllegalArgumentException("该分镜尚未生成图片描述词，请先推理");
        }
        Preset preset = presetRepository.findByNovelId(shot.getNovelId()).orElse(null);
        List<PresetHighlight> highlights = shot.getPresetHighlights();
        if (highlights == null || highlights.isEmpty()) {
            highlights = PresetHighlightSupport.matchPresetHighlights(preset, shot.getPromptText());
        }
        if (highlights == null || highlights.isEmpty()) {
            throw new IllegalArgumentException("该分镜未匹配到高亮预设项，无法垫图：请先点击预设列高亮角色/场景/道具");
        }
        List<PresetReference> references = PresetHighlightSupport.resolveReferences(preset, highlights);
        if (references.isEmpty()) {
            throw new IllegalArgumentException("高亮预设项缺少公网主图，无法垫图：请先上传预设主图（可点「一键链接」）");
        }
        if (shotRepository.claimForGeneration(shotId) > 0) {
            shotTaskRunner.submitGeneration(shotId, resolvedModelId);
            return new BatchSubmitResult(1, Collections.<String>emptyList());
        }
        return new BatchSubmitResult(0, Collections.<String>emptyList());
    }

    /**
     * 校验图片模型是否支持垫图图生图（优先 IMAGE_EDIT，兼容 IMAGE_COMPOSE）。
     */
    private void requireReferenceModel(String modelId) {
        boolean supported = modelCatalogService.supportsCapability(modelId, Capability.IMAGE_EDIT)
                || modelCatalogService.supportsCapability(modelId, Capability.IMAGE_COMPOSE);
        if (!supported) {
            throw new IllegalArgumentException(
                    "当前图片模型不支持垫图图生图，请到漫画设置更换支持图生图的模型（如 gpt-image-2.5 / 2.6）");
        }
    }

    /**
     * 解析分镜可用的预设垫图参考：高亮为空时按推理词即时匹配预设名称。
     */
    private List<PresetReference> resolveShotReferences(Preset preset, Shot shot) {
        List<PresetHighlight> highlights = shot.getPresetHighlights();
        if (highlights == null || highlights.isEmpty()) {
            highlights = PresetHighlightSupport.matchPresetHighlights(preset, shot.getPromptText());
        }
        return PresetHighlightSupport.resolveReferences(preset, highlights);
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
