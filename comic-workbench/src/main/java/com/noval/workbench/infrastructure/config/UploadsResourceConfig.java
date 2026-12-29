package com.noval.workbench.infrastructure.config;

import com.noval.workbench.infrastructure.storage.LocalImageStorage;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 本地生成图片的静态资源映射：/uploads/** -> 本地 uploads 目录
 */
@Configuration
public class UploadsResourceConfig implements WebMvcConfigurer {

    private final LocalImageStorage localStorage;

    public UploadsResourceConfig(LocalImageStorage localStorage) {
        this.localStorage = localStorage;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String location = localStorage.getUploadsRoot().toUri().toString();
        if (!location.endsWith("/")) {
            location = location + "/";
        }
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(location);
    }
}
