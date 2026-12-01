package com.unispace.infrastructure.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

@Configuration(proxyBeanMethods = false)
class NotificationOperationRules {
    @Bean
    SecurityConfiguration.OperationRules notificationRules() {
        return rules -> {
            rules.requestMatchers(HttpMethod.GET, "/api/v1/me/notifications", "/api/v1/me/notifications/unread-count",
                    "/api/v1/me/notification-preferences", "/api/v1/me/notifications/{notificationId}/destination").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.PATCH, "/api/v1/me/notifications/{notificationId}").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.POST, "/api/v1/me/notifications/mark-all-read").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.DELETE, "/api/v1/me/notifications/{notificationId}").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.PUT, "/api/v1/me/notification-preferences/{category}").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.POST, "/api/v1/me/push-endpoint/challenge").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.PUT, "/api/v1/me/push-endpoint").hasAuthority("ACCESS");
            rules.requestMatchers(HttpMethod.DELETE, "/api/v1/me/push-endpoint").hasAuthority("ACCESS");
        };
    }
}
