package com.noval.workbench.application;

import com.noval.workbench.domain.model.Prompt;
import com.noval.workbench.domain.repository.PromptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 启动时写入默认推理模板；已有任意推理模板时不重复插入。
 */
@Component
public class InferencePromptTemplateSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(InferencePromptTemplateSeeder.class);

    private final PromptRepository promptRepository;

    public InferencePromptTemplateSeeder(PromptRepository promptRepository) {
        this.promptRepository = promptRepository;
    }

    @Override
    public void run(String... args) {
        List<Prompt> existing = promptRepository.findByCategory(InferencePromptTemplateSupport.CATEGORY);
        if (existing != null && !existing.isEmpty()) {
            return;
        }
        String content = InferencePromptTemplateSupport.loadBundledDefaultContent();
        InferencePromptTemplateSupport.parse(content);
        promptRepository.save(Prompt.builder()
                .title(InferencePromptTemplateSupport.DEFAULT_TITLE)
                .category(InferencePromptTemplateSupport.CATEGORY)
                .content(content)
                .build());
        log.info("已写入默认推理模板: {}", InferencePromptTemplateSupport.DEFAULT_TITLE);
    }
}
