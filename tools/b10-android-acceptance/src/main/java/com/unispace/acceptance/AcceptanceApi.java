package com.unispace.acceptance;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import org.json.JSONException;
import org.json.JSONObject;

final class AcceptanceApi {
    static final String ORIGIN = "https://10.0.2.2:18443";
    private final SSLSocketFactory tls;

    AcceptanceApi(byte[] certificate) throws Exception {
        var certificates = CertificateFactory.getInstance("X.509")
                .generateCertificates(new ByteArrayInputStream(certificate));
        require(certificates.size() == 1, "Select one isolated API certificate");
        var anchor = (X509Certificate) certificates.iterator().next();
        anchor.checkValidity();
        var trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        trust.setCertificateEntry("b10-acceptance", anchor);
        var managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);
        var context = SSLContext.getInstance("TLS");
        context.init(null, managers.getTrustManagers(), null);
        tls = context.getSocketFactory();
    }

    JSONObject expect(String method, String path, String bearer, JSONObject body, int status, String code) throws Exception {
        var connection = (HttpsURLConnection) new URL(ORIGIN + "/api/v1" + path).openConnection();
        connection.setSSLSocketFactory(tls);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(20_000);
        connection.setRequestMethod(method);
        connection.setRequestProperty("Accept", "application/json, application/problem+json");
        if (bearer != null) {
            connection.setRequestProperty("Authorization", "Bearer " + bearer);
        }
        try {
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setFixedLengthStreamingMode(bytes.length);
                try (var output = connection.getOutputStream()) {
                    output.write(bytes);
                }
            }
            int actual = connection.getResponseCode();
            try (var input = actual < 400 ? connection.getInputStream() : connection.getErrorStream()) {
                if (actual != status || code != null) {
                    String problem = problemCode(input);
                    if (actual != status || !code.equals(problem)) {
                        throw new CheckFailed(method + " " + path.replaceAll("/[ep]_\\d+/", "/{challenge}/")
                                + " returned HTTP " + actual + (problem.isEmpty() ? "" : " " + problem));
                    }
                    return new JSONObject();
                }
                return status == 204 ? new JSONObject() : new JSONObject(new String(read(input, 65_536), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String problemCode(InputStream input) throws IOException {
        if (input == null) return "";
        var text = new String(read(input, 65_536), StandardCharsets.UTF_8);
        try {
            var body = new JSONObject(text);
            String code = body.optString("code");
            return code.matches("[A-Z][A-Z0-9_]{0,79}") ? code : "";
        } catch (JSONException ignored) {
            return "";
        }
    }

    static byte[] read(InputStream input, int limit) throws IOException {
        if (input == null) throw new IOException("Response has no body");
        var output = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        for (int count; (count = input.read(chunk)) != -1; ) {
            if (output.size() + count > limit) throw new IOException("Input exceeds the acceptance limit");
            output.write(chunk, 0, count);
        }
        return output.toByteArray();
    }

    static void require(boolean valid, String message) throws CheckFailed {
        if (!valid) throw new CheckFailed(message);
    }

    static final class CheckFailed extends IOException {
        CheckFailed(String message) { super(message); }
    }
}
