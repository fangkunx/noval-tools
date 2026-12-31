package com.noval.workbench.application;

import com.noval.workbench.domain.model.Prompt;
import com.noval.workbench.domain.model.PromptCategory;
import com.noval.workbench.domain.repository.PromptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 启动时写入默认的预设生图后缀；各分类下已有任意提示词时不重复插入。
 * 默认内容来自 classpath:/prompts/ 下的资源文件，避免在代码中硬编码提示词。
 */
@Component
public class PresetImageSuffixPromptSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(PresetImageSuffixPromptSeeder.class);

    public static final String COMMON_CATEGORY = PromptCategory.PRESET_IMAGE_SUFFIX.name();
    public static final String SCENE_CATEGORY = PromptCategory.PRESET_SCENE_SUFFIX.name();
    public static final String PROP_CATEGORY = PromptCategory.PRESET_PROP_SUFFIX.name();

    private static final SeedDefinition[] SEEDS = {
            new SeedDefinition(COMMON_CATEGORY, "场景/道具禁止后缀", "prompts/preset-image-suffix.txt"),
            new SeedDefinition(SCENE_CATEGORY, "场景生图限定后缀", "prompts/preset-scene-suffix.txt"),
            new SeedDefinition(PROP_CATEGORY, "道具生图限定后缀", "prompts/preset-prop-suffix.txt")
    };

    private final PromptRepository promptRepository;

    public PresetImageSuffixPromptSeeder(PromptRepository promptRepository) {
        this.promptRepository = promptRepository;
    }

    @Override
    public void run(String... args) {
        for (SeedDefinition seed : SEEDS) {
            List<Prompt> existing = promptRepository.findByCategory(seed.category);
            if (existing != null && !existing.isEmpty()) {
                continue;
            }
            String content = loadResource(seed.resourcePath);
            if (content.isEmpty()) {
                log.warn("预设生图后缀默认资源为空，跳过写入: {}", seed.resourcePath);
                continue;
            }
            promptRepository.save(Prompt.builder()
                    .title(seed.title)
                    .category(seed.category)
                    .content(content)
                    .build());
            log.info("已写入默认预设生图后缀: {}", seed.title);
        }
    }

    private static String loadResource(String resourcePath) {
        try (InputStream in = PresetImageSuffixPromptSeeder.class.getClassLoader()
                .getResourceAsStream(resourcePath)) {
            if (in == null) {
                return "";
            }
            return StreamUtils.copyToString(in, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    private static class SeedDefinition {
        private final String category;
        private final String title;
        private final String resourcePath;

        private SeedDefinition(String category, String title, String resourcePath) {
            this.category = category;
            this.title = title;
            this.resourcePath = resourcePath;
        }
    }
}
