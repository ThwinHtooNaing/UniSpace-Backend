package com.unispace.infrastructure.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

@Configuration(proxyBeanMethods = false)
class UploadOperationRules {
    @Bean
    SecurityConfiguration.OperationRules uploadRules() {
        return rules -> {
            rules.requestMatchers(HttpMethod.GET, "/api/v1/uploads/{uploadId}", "/api/v1/me/uploads")
                    .hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.POST, "/api/v1/channels/{channelId}/uploads",
                    "/api/v1/uploads/{uploadId}/parts/{partNumber}/authorization",
                    "/api/v1/uploads/{uploadId}/complete", "/api/v1/uploads/{uploadId}/cancel",
                    "/api/v1/uploads/{uploadId}/retry").hasAuthority("ACCESS");
        };
    }
}
