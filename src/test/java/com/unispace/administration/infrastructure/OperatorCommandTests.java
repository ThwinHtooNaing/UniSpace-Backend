package com.unispace.administration.infrastructure;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.unispace.administration.application.FirstAdminApprovalAuthority.Nomination;
import com.unispace.administration.application.FirstAdminProvisioningService;
import com.unispace.administration.application.InitialPolicySeedService;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OperatorCommandTests {
    private static final String ISSUER = "https://deployment.test";
    private static final String TARGET = "fixture-target";
    private static final String REFERENCE = "change/42";
    private final UUID operation = UUID.randomUUID();
    @TempDir Path directory;
    private Path assertion;
    private RSAKey key;
    private OperatorCommand command;
    private InitialPolicySeedService policy;
    private FirstAdminProvisioningService admin;

    @BeforeEach
    void configure() throws Exception {
        key = new RSAKeyGenerator(3072).keyID("fixture").generate();
        var jwks = Files.writeString(directory.resolve("public.json"), new JWKSet(key.toPublicJWK()).toString());
        assertion = directory.resolve("assertion");
        policy = mock(InitialPolicySeedService.class);
        admin = mock(FirstAdminProvisioningService.class);
        var beans = new StaticListableBeanFactory();
        beans.addBean("policy", policy);
        beans.addBean("admin", admin);
        command = new OperatorCommand(new MockEnvironment().withProperty("unispace.operator.issuer", ISSUER)
                .withProperty("unispace.operator.target", TARGET).withProperty("unispace.operator.approval-file", assertion.toString())
                .withProperty("unispace.operator.verification-jwks", jwks.toString())
                .withProperty("unispace.operator.student-id-pattern", "R[0-9]{4}")
                .withProperty("unispace.operator.designated-email", "fixture@rsu.ac.th"),
                beans.getBeanProvider(InitialPolicySeedService.class), beans.getBeanProvider(FirstAdminProvisioningService.class));
    }

    @Test
    void verifiesPolicyDigestAndDispatchesApprovedPolicyCommand() throws Exception {
        approve(claims("INITIAL_POLICY_SEEDED").claim("policyDigest", "fixture-digest"), key);
        assertThat(command.authorizeInitialPolicySeed(operation, REFERENCE, "wrong")).isEmpty();
        assertThat(command.authorizeInitialPolicySeed(operation, REFERENCE, "fixture-digest")).get()
                .satisfies(operator -> assertThat(operator.subject()).isEqualTo("fixture-operator"));
        when(policy.seed(operation, REFERENCE, "R[0-9]{4}")).thenReturn(InitialPolicySeedService.Result.SEEDED);
        command.run(new DefaultApplicationArguments());
        verify(policy).seed(operation, REFERENCE, "R[0-9]{4}");
        verifyNoInteractions(admin);
    }

    @Test
    void checksTargetIssuerSignatureExpiryAndExactNomination() throws Exception {
        var nomination = new Nomination(operation, REFERENCE, BigInteger.valueOf(7), BigInteger.valueOf(8));
        var approval = claims("FIRST_ADMIN_PROVISIONED").claim("userId", "7").claim("sessionId", "8");
        approve(approval.claim("target", "other-target"), key);
        assertThatThrownBy(() -> command.authorizeFirstAdmin(nomination)).isInstanceOf(SecurityException.class);
        approve(approval.claim("target", TARGET).expirationTime(Date.from(Instant.now().minusSeconds(1))), key);
        assertThatThrownBy(() -> command.authorizeFirstAdmin(nomination)).isInstanceOf(SecurityException.class);
        approve(approval.expirationTime(Date.from(Instant.now().plusSeconds(150))), new RSAKeyGenerator(3072).generate());
        assertThatThrownBy(() -> command.authorizeFirstAdmin(nomination)).isInstanceOf(SecurityException.class);
        approve(approval, key);
        assertThat(command.authorizeFirstAdmin(new Nomination(operation, REFERENCE, BigInteger.valueOf(7),
                BigInteger.ONE))).isEmpty();
        assertThat(command.authorizeFirstAdmin(nomination)).get().satisfies(grant ->
                assertThat(grant.designatedUniversityEmail()).isEqualTo("fixture@rsu.ac.th"));
        when(admin.provision(nomination)).thenReturn(FirstAdminProvisioningService.Result.GRANTED);
        command.run(new DefaultApplicationArguments());
        verify(admin).provision(nomination);
        verifyNoInteractions(policy);
    }

    private JWTClaimsSet.Builder claims(String kind) {
        var now = Instant.now();
        return new JWTClaimsSet.Builder().issuer(ISSUER).subject("fixture-operator").audience("unispace-operator")
                .issueTime(Date.from(now.minusSeconds(5))).expirationTime(Date.from(now.plusSeconds(120)))
                .claim("operation", kind).claim("operationId", operation.toString()).claim("changeReference", REFERENCE)
                .claim("target", TARGET);
    }

    private void approve(JWTClaimsSet.Builder claims, RSAKey signingKey) throws Exception {
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("fixture").build(), claims.build());
        jwt.sign(new RSASSASigner(signingKey));
        Files.writeString(assertion, jwt.serialize());
    }
}
