package com.unispace.administration.infrastructure;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.unispace.administration.application.FirstAdminApprovalAuthority;
import com.unispace.administration.application.FirstAdminProvisioningService;
import com.unispace.administration.application.InitialPolicySeedService;
import com.unispace.administration.application.PolicySeedApprovalAuthority;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ParseException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnNotWebApplication
@ConditionalOnProperty(prefix = "unispace.operator", name = "enabled", havingValue = "true")
public class OperatorCommand implements ApplicationRunner, PolicySeedApprovalAuthority, FirstAdminApprovalAuthority {
    private static final String PREFIX = "unispace.operator.";
    private static final String AUDIENCE = "unispace-operator";
    private final Environment settings;
    private final ObjectProvider<InitialPolicySeedService> policies;
    private final ObjectProvider<FirstAdminProvisioningService> admins;

    public OperatorCommand(Environment settings, ObjectProvider<InitialPolicySeedService> policies,
                    ObjectProvider<FirstAdminProvisioningService> admins) {
        this.settings = settings;
        this.policies = policies;
        this.admins = admins;
    }

    @Override
    public void run(ApplicationArguments args) {
        var claims = verifiedClaims();
        try {
            UUID operation = UUID.fromString(claims.getStringClaim("operationId"));
            String reference = claims.getStringClaim("changeReference");
            Enum<?> result = switch (claims.getStringClaim("operation")) {
                case "INITIAL_POLICY_SEEDED" -> policies.getObject().seed(operation, reference, setting("student-id-pattern"));
                case "FIRST_ADMIN_PROVISIONED" -> admins.getObject().provision(new Nomination(operation, reference,
                        new BigInteger(claims.getStringClaim("userId")), new BigInteger(claims.getStringClaim("sessionId"))));
                default -> throw denied();
            };
            LoggerFactory.getLogger(OperatorCommand.class).info("Operator command result {}", result.name());
        } catch (ParseException | RuntimeException invalid) {
            throw denied();
        }
    }

    @Override
    public Optional<Operator> authorizeInitialPolicySeed(UUID operationId, String changeReference, String policyDigest) {
        var claims = verifiedClaims();
        return bound(claims, "INITIAL_POLICY_SEEDED", operationId, changeReference) && matches(claims, "policyDigest", policyDigest)
                ? Optional.of(new Operator(claims.getIssuer(), claims.getSubject())) : Optional.empty();
    }

    @Override
    public Optional<ApprovedGrant> authorizeFirstAdmin(Nomination nomination) {
        var claims = verifiedClaims();
        if (!bound(claims, "FIRST_ADMIN_PROVISIONED", nomination.operationId(), nomination.changeReference())
                || !matches(claims, "userId", nomination.userId().toString())
                || !matches(claims, "sessionId", nomination.sessionId().toString())) return Optional.empty();
        return Optional.of(new ApprovedGrant(new Operator(claims.getIssuer(), claims.getSubject()), setting("designated-email")));
    }

    private JWTClaimsSet verifiedClaims() {
        try {
            var jwt = SignedJWT.parse(read(setting("approval-file"), 8192).strip());
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm()) || jwt.getHeader().getKeyID() == null) throw denied();
            var matching = JWKSet.parse(read(setting("verification-jwks"), 32768)).getKeys().stream()
                    .filter(key -> jwt.getHeader().getKeyID().equals(key.getKeyID())).toList();
            if (matching.size() != 1 || !(matching.getFirst() instanceof RSAKey key) || key.isPrivate()
                    || key.size() < 3072 || !jwt.verify(new RSASSAVerifier(key))) throw denied();
            var claims = jwt.getJWTClaimsSet();
            var now = Instant.now();
            var issued = claims.getIssueTime().toInstant();
            var expiry = claims.getExpirationTime().toInstant();
            if (!setting("issuer").equals(claims.getIssuer()) || !List.of(AUDIENCE).equals(claims.getAudience())
                    || claims.getSubject() == null || claims.getSubject().isBlank()
                    || !matches(claims, "target", setting("target")) || !expiry.isAfter(now) || !expiry.isAfter(issued)
                    || issued.isAfter(now) || expiry.isAfter(issued.plusSeconds(300))
                    || claims.getNotBeforeTime() != null && claims.getNotBeforeTime().toInstant().isAfter(now)) throw denied();
            return claims;
        } catch (IOException | ParseException | com.nimbusds.jose.JOSEException | RuntimeException invalid) {
            throw denied();
        }
    }

    private static boolean bound(JWTClaimsSet claims, String operation, UUID id, String reference) {
        return matches(claims, "operation", operation) && matches(claims, "operationId", id.toString())
                && matches(claims, "changeReference", reference);
    }

    private static boolean matches(JWTClaimsSet claims, String field, String value) {
        return value != null && value.equals(claims.getClaim(field));
    }

    private String setting(String name) {
        String value = settings.getProperty(PREFIX + name);
        if (value == null || value.isBlank()) throw denied();
        return value;
    }

    private static String read(String path, int max) throws IOException {
        try (var input = Files.newInputStream(Path.of(path))) {
            byte[] bytes = input.readNBytes(max + 1);
            if (bytes.length > max) throw denied();
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static SecurityException denied() { return new SecurityException("Operator command was not confirmed"); }
}
