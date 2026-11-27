package com.unispace.infrastructure.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

@Configuration(proxyBeanMethods = false)
class FileOperationRules {
    @Bean
    SecurityConfiguration.OperationRules fileRules() {
        return rules -> {
            rules.requestMatchers(HttpMethod.GET, "/api/v1/channels/{channelId}/files",
                    "/api/v1/channels/{channelId}/trash", "/api/v1/files/{fileId}", "/api/v1/files/{fileId}/preview",
                    "/api/v1/files/{fileId}/video-progress").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.POST, "/api/v1/files/{fileId}/view-grants",
                    "/api/v1/files/{fileId}/download-grants", "/api/v1/files/{fileId}/move",
                    "/api/v1/files/{fileId}/trash", "/api/v1/files/{fileId}/restore").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.PUT, "/api/v1/files/{fileId}/video-progress").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.PATCH, "/api/v1/files/{fileId}/name").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.DELETE, "/api/v1/files/{fileId}").hasAuthority("ACCESS");
        };
    }
}
