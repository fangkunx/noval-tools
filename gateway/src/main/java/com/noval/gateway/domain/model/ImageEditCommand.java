package com.noval.gateway.domain.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable image edit command object (image-to-image).
 */
public class ImageEditCommand {

    private final String model;
    private final String prompt;
    private final String image;        // Base64 encoded image or URL (single image, backward compatible)
    private final List<String> images; // Base64 encoded images or URLs (multi reference images)
    private final String mask;         // Base64 encoded mask or URL (optional)
    private final Integer n;
    private final String size;
    private final String responseFormat;
    private final Float strength;      // Image edit strength (0.0-1.0)

    private ImageEditCommand(Builder builder) {
        this.model = builder.model;
        this.prompt = builder.prompt;
        this.image = builder.image;
        this.images = builder.images == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(builder.images));
        this.mask = builder.mask;
        this.n = builder.n;
        this.size = builder.size;
        this.responseFormat = builder.responseFormat;
        this.strength = builder.strength;
    }

    public String getModel() {
        return model;
    }

    public String getPrompt() {
        return prompt;
    }

    public String getImage() {
        if (image != null && !image.isEmpty()) {
            return image;
        }
        return images.isEmpty() ? null : images.get(0);
    }

    /**
     * 全部参考图：优先返回多图列表；未设置多图时退回单图 image。
     */
    public List<String> getImages() {
        List<String> result = new ArrayList<>();
        if (images != null && !images.isEmpty()) {
            for (String item : images) {
                if (item != null && !item.trim().isEmpty()) {
                    result.add(item.trim());
                }
            }
        }
        if (result.isEmpty() && image != null && !image.trim().isEmpty()) {
            result.add(image.trim());
        }
        return result;
    }

    public String getMask() {
        return mask;
    }

    public Integer getN() {
        return n;
    }

    public String getSize() {
        return size;
    }

    public String getResponseFormat() {
        return responseFormat;
    }

    public Float getStrength() {
        return strength;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private String model;
        private String prompt;
        private String image;
        private List<String> images;
        private String mask;
        private Integer n = 1;
        private String size;  // 默认为 null，由 Provider 根据模型设置默认值
        private String responseFormat = "url";
        private Float strength = 0.75f;

        public Builder model(String model) {
            this.model = model;
            return this;
        }

        public Builder prompt(String prompt) {
            this.prompt = prompt;
            return this;
        }

        public Builder image(String image) {
            this.image = image;
            return this;
        }

        public Builder images(List<String> images) {
            this.images = images == null ? null : new ArrayList<>(images);
            return this;
        }

        public Builder mask(String mask) {
            this.mask = mask;
            return this;
        }

        public Builder n(Integer n) {
            this.n = n;
            return this;
        }

        public Builder size(String size) {
            this.size = size;
            return this;
        }

        public Builder responseFormat(String responseFormat) {
            this.responseFormat = responseFormat;
            return this;
        }

        public Builder strength(Float strength) {
            this.strength = strength;
            return this;
        }

        public ImageEditCommand build() {
            if (prompt == null || prompt.isEmpty()) {
                throw new IllegalArgumentException("Prompt cannot be empty");
            }
            boolean hasSingle = image != null && !image.trim().isEmpty();
            boolean hasMultiple = false;
            if (images != null) {
                for (String item : images) {
                    if (item != null && !item.trim().isEmpty()) {
                        hasMultiple = true;
                        break;
                    }
                }
            }
            if (!hasSingle && !hasMultiple) {
                throw new IllegalArgumentException("At least one image is required");
            }
            return new ImageEditCommand(this);
        }
    }
}
