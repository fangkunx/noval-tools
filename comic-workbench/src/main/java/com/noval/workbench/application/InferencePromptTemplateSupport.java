package com.noval.workbench.application;

import com.noval.workbench.domain.model.PromptCategory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 推理提示词模板解析与渲染支持。
 *
 * 模板约定：
 * 1. content 使用 "## system" 与 "## user" 两个标题行分成两段；
 * 2. 只替换约定的 5 个精确占位符，其他花括号内容原样保留；
 * 3. 占位符对应数据为空时替换为空字符串。
 */
public final class InferencePromptTemplateSupport {

    public static final String CATEGORY = PromptCategory.INFERENCE_TEMPLATE.getName();
    public static final String DEFAULT_TITLE = "竖版韩漫分镜统筹（默认）";

    private static final String DEFAULT_TEMPLATE_RESOURCE = "inference/default-inference-prompt.md";

    private static final String SYSTEM_MARKER = "## system";
    private static final String USER_MARKER = "## user";

    private static final String PLOT_SUMMARY = "{全局剧情梗概}";
    private static final String GLOBAL_PRESETS = "{小说对应的全局预设（角色 + 场景）}";
    private static final String PREVIOUS_SHOTS = "{小说前30行分镜}";
    private static final String CURRENT_SHOT = "{当前行「画面内容」}";
    private static final String NEXT_SHOTS = "{后30行分镜}";

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile(
            "\\{(?:全局剧情梗概|小说对应的全局预设（角色 \\+ 场景）|小说前30行分镜|当前行「画面内容」|后30行分镜)\\}");

    private InferencePromptTemplateSupport() {
    }

    /**
     * 解析模板为 system / user 两段，缺少标记或某段为空时抛出 IllegalArgumentException。
     */
    public static ParsedTemplate parse(String content) {
        if (content == null || content.trim().isEmpty()) {
            throw new IllegalArgumentException("推理模板内容不能为空");
        }
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        int systemLine = -1;
        int userLine = -1;
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if (systemLine < 0 && SYSTEM_MARKER.equalsIgnoreCase(trimmed)) {
                systemLine = i;
            } else if (userLine < 0 && USER_MARKER.equalsIgnoreCase(trimmed)) {
                userLine = i;
            }
        }
        if (systemLine < 0 || userLine < 0) {
            throw new IllegalArgumentException("推理模板必须同时包含 ## system 和 ## user 两个标题行");
        }
        if (systemLine > userLine) {
            throw new IllegalArgumentException("推理模板顺序应为 ## system 在前、## user 在后");
        }
        String systemPrompt = joinLines(lines, systemLine + 1, userLine).trim();
        if (systemPrompt.isEmpty()) {
            throw new IllegalArgumentException("推理模板的 ## system 段不能为空");
        }
        String userPrompt = joinLines(lines, userLine + 1, lines.length).trim();
        if (userPrompt.isEmpty()) {
            throw new IllegalArgumentException("推理模板的 ## user 段不能为空");
        }
        return new ParsedTemplate(systemPrompt, userPrompt);
    }

    /**
     * 按固定占位符渲染模板，未约定的花括号内容原样保留。
     */
    public static String render(String template, RenderValues values) {
        if (template == null) {
            return "";
        }
        RenderValues safeValues = values != null ? values : new RenderValues(null, null, null, null, null);
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(template);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String token = matcher.group();
            String replacement;
            if (PLOT_SUMMARY.equals(token)) {
                replacement = nullToEmpty(safeValues.getPlotSummary());
            } else if (GLOBAL_PRESETS.equals(token)) {
                replacement = nullToEmpty(safeValues.getGlobalPresets());
            } else if (PREVIOUS_SHOTS.equals(token)) {
                replacement = nullToEmpty(safeValues.getPreviousShots());
            } else if (CURRENT_SHOT.equals(token)) {
                replacement = nullToEmpty(safeValues.getCurrentShot());
            } else {
                replacement = nullToEmpty(safeValues.getNextShots());
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /**
     * 读取 classpath 内置默认模板。
     */
    public static String loadBundledDefaultContent() {
        ClassLoader classLoader = InferencePromptTemplateSupport.class.getClassLoader();
        InputStream in = classLoader.getResourceAsStream(DEFAULT_TEMPLATE_RESOURCE);
        if (in == null) {
            throw new IllegalStateException("缺少内置推理模板资源: " + DEFAULT_TEMPLATE_RESOURCE);
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取内置推理模板失败: " + e.getMessage(), e);
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // ignore
            }
        }
    }

    private static String joinLines(String[] lines, int from, int toExclusive) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < toExclusive && i < lines.length; i++) {
            if (i > from) {
                sb.append('\n');
            }
            sb.append(lines[i]);
        }
        return sb.toString();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    public static final class ParsedTemplate {
        private final String systemPrompt;
        private final String userPrompt;

        public ParsedTemplate(String systemPrompt, String userPrompt) {
            this.systemPrompt = systemPrompt;
            this.userPrompt = userPrompt;
        }

        public String getSystemPrompt() { return systemPrompt; }
        public String getUserPrompt() { return userPrompt; }
    }

    public static final class RenderValues {
        private final String plotSummary;
        private final String globalPresets;
        private final String previousShots;
        private final String currentShot;
        private final String nextShots;

        public RenderValues(String plotSummary, String globalPresets,
                            String previousShots, String currentShot, String nextShots) {
            this.plotSummary = plotSummary;
            this.globalPresets = globalPresets;
            this.previousShots = previousShots;
            this.currentShot = currentShot;
            this.nextShots = nextShots;
        }

        public String getPlotSummary() { return plotSummary; }
        public String getGlobalPresets() { return globalPresets; }
        public String getPreviousShots() { return previousShots; }
        public String getCurrentShot() { return currentShot; }
        public String getNextShots() { return nextShots; }
    }
}
