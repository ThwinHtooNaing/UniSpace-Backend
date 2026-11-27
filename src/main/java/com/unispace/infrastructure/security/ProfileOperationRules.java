package com.unispace.infrastructure.security;

import com.unispace.identity.application.GoogleIdentityVerifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

@Configuration(proxyBeanMethods = false)
class ProfileOperationRules {
    @Bean
    SecurityConfiguration.OperationRules profileRules(ObjectProvider<GoogleIdentityVerifier> google) {
        return rules -> {
            rules.requestMatchers(HttpMethod.GET, "/api/v1/me/profile", "/api/v1/me/linked-providers")
                    .hasAuthority("ACCESS");
            if (google.getIfAvailable() != null) {
                rules.requestMatchers(HttpMethod.POST, "/api/v1/me/linked-providers").hasAuthority("ACCESS");
            }
        };
    }
}
