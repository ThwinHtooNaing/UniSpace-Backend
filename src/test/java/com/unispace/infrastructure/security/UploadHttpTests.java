package com.unispace.infrastructure.security;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.unispace.identity.application.AuthenticationStateService;
import com.unispace.identity.application.AuthenticationStateService.AccessSession;
import com.unispace.identity.application.AuthenticationStateService.FlowStep;
import com.unispace.identity.application.AuthenticationStateService.Role;
import com.unispace.uploads.api.UploadsController;
import com.unispace.uploads.application.UploadService;
import com.unispace.uploads.application.UploadStorage;
import java.math.BigInteger;
import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = UploadHttpTests.TestWeb.class)
class UploadHttpTests {
    private static final String ROOT = "/api/v1/uploads/7";
    @TempDir static Path keys;
    @Autowired WebApplicationContext context;
    @Autowired UniSpaceJwtService tokens;
    @Autowired AuthenticationStateService state;
    @Autowired UploadService uploads;
    MockMvc http;

    @DynamicPropertySource
    static void bindKeys(DynamicPropertyRegistry registry) throws Exception {
        var key = JwtKeyConfigurationTests.key("upload-http", 3072);
        var jwt = JwtKeyConfigurationTests.writeKeys(keys, key, key.toPublicJWK());
        registry.add("unispace.jwt.issuer", jwt::issuer);
        registry.add("unispace.jwt.keys.kid", jwt.keys()::kid);
        registry.add("unispace.jwt.keys.signing", jwt.keys()::signing);
        registry.add("unispace.jwt.keys.verification", jwt.keys()::verification);
    }

    @BeforeEach
    void setup() {
        reset(state, uploads);
        http = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void missingFlowAndInvalidatedSessionCredentialsCannotEnterTheUploadController() throws Exception {
        http.perform(get(ROOT)).andExpect(status().isUnauthorized());
        var id = BigInteger.ONE;
        when(state.flowStep(eq(id), eq(id), any())).thenReturn(Optional.of(FlowStep.PROFILE_REQUIRED));
        var flow = tokens.issueFlow(id, id, tokens.newFlowTokenId());
        http.perform(post(ROOT + "/complete").header("Authorization", "Bearer " + flow))
                .andExpect(status().isForbidden());
        http.perform(post(ROOT + "/cancel").header("Authorization", "Bearer " + tokens.issueAccess(id, id)))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(uploads);
    }

    @Test
    void signedUrlsHaveNoStoreAndTheClientCannotSupplyPartMetadata() throws Exception {
        var id = BigInteger.ONE;
        when(state.accessRole(id, id)).thenReturn(Optional.of(Role.STUDENT));
        when(uploads.authorize(new AccessSession(id, id), BigInteger.valueOf(7), 1))
                .thenReturn(new UploadStorage.Authorization(URI.create("https://upload.example.invalid/fixture"),
                        Map.of("Content-Length", List.of("64")), Instant.parse("2026-11-27T03:00:00Z")));
        var auth = "Bearer " + tokens.issueAccess(id, id);
        http.perform(post(ROOT + "/parts/1/authorization").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.headers.Content-Length[0]").value("64"));
        http.perform(post(ROOT + "/parts/1/authorization").header("Authorization", auth).content("test"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        http.perform(put(ROOT + "/parts/1").header("Authorization", auth))
                .andExpect(status().isForbidden());
        http.perform(post("/api/v1/channels/7/uploads").header("Authorization", auth)
                        .header("Idempotency-Key", "key-a").contentType("application/json").content("""
                                {"filename":"x.pdf","category":"PDF","mimeType":"application/pdf",
                                 "sizeBytes":20,"storageKey":"some-key"}
                                """))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfiguration.class, UploadOperationRules.class, UploadsController.class})
    static class TestWeb {
        @Bean JsonMapper mapper() { return JsonMapper.builder().build(); }
        @Bean AuthenticationStateService state() { return mock(AuthenticationStateService.class); }
        @Bean UploadService uploads() { return mock(UploadService.class); }
    }
}
