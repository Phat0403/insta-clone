package dev.instaclone.worker.media;

import dev.instaclone.worker.media.processing.ImagePipeline;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The media pipeline. Creating the {@link ImagePipeline} loads libvips, so a worker without it
 * fails at startup rather than on the first upload.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MediaProcessingProperties.class)
public class MediaConfiguration {

    @Bean
    ImagePipeline imagePipeline() {
        return new ImagePipeline();
    }
}
