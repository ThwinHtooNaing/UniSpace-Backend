package com.unispace.identity.api;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
class PublicChallengeSource {
    private static final String CLIENT_ADDRESS = "X-UniSpace-Client-IP";
    private final Set<String> trustedIngress;

    PublicChallengeSource(Environment environment) {
        String configured = environment.getProperty("unispace.auth.challenge.trusted-ingress", "");
        trustedIngress = configured.isBlank() ? Set.of() : Arrays.stream(configured.split(",", -1))
                .map(String::strip).map(PublicChallengeSource::literal).collect(Collectors.toUnmodifiableSet());
    }

    String address(HttpServletRequest request) {
        String peer = literal(request.getRemoteAddr());
        if (!trustedIngress.contains(peer)) return peer;
        var supplied = Collections.list(request.getHeaders(CLIENT_ADDRESS));
        if (supplied.size() != 1) return peer;
        try {
            return literal(supplied.getFirst());
        } catch (IllegalArgumentException invalid) {
            return peer;
        }
    }

    private static String literal(String value) {
        if (value != null && (value.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")
                || value.indexOf(':') >= 0 && value.matches("[0-9A-Fa-f:.]+"))) {
            try {
                return InetAddress.getByName(value).getHostAddress();
            } catch (UnknownHostException invalid) {
                throw new IllegalArgumentException("Invalid ingress address");
            }
        }
        throw new IllegalArgumentException("Invalid ingress address");
    }
}
