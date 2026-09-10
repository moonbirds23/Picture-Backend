package com.moonbird.picturebackend.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

import java.util.LinkedHashSet;
import java.util.Set;

/** Shared business limits for every picture-ingestion entry point. */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.upload")
public class PictureUploadProperties {

    private DataSize maxImageSize = DataSize.ofMegabytes(10);

    private Set<String> allowedMimeTypes = new LinkedHashSet<>(Set.of(
            "image/jpeg", "image/png", "image/webp"));
}
