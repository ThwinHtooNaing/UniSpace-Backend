import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.regex.Pattern;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

class GoogleExchangeFixture {
    private static final Pattern TOKEN = Pattern.compile("\"idToken\"\\s*:\\s*\"fixture-(normal|rejection|malformed|truncated|disconnect)\"");
    private static final Pattern CHALLENGE = Pattern.compile("\"challengeId\"\\s*:\\s*\"(fixture-\\d+)\"");
    private final HashMap<String, Integer> exchanges = new HashMap<>();
    private int challenges;

    public static void main(String[] args) throws Exception {
        char[] password = System.getenv("B10_EXCHANGE_FIXTURE_STORE_PASSWORD").toCharArray();
        var store = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(Path.of(args[0]))) { store.load(input, password); }
        var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(store, password);
        var tls = SSLContext.getInstance("TLS");
        tls.init(managers.getKeyManagers(), null, null);
        var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 18443), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.createContext("/api/v1/", new GoogleExchangeFixture()::route);
        server.start();
        System.out.println("HTTPS fixture ready");
        new CountDownLatch(1).await();
    }

    private void route(HttpExchange request) throws IOException {
        try (request) {
            String path = request.getRequestURI().getPath();
            String bearer = request.getRequestHeaders().getFirst("Authorization");
            switch (path) {
                case "/api/v1/me/profile" -> problem(request, bearer == null ? 401 : 403,
                        bearer == null ? "AUTHENTICATION_REQUIRED" : "ACCESS_DENIED", false);
                case "/api/v1/me/onboarding" -> {
                    if ("Bearer restricted-fixture".equals(bearer)) reply(request, 200, "{}", false);
                    else problem(request, 401, "AUTHENTICATION_REQUIRED", false);
                }
                case "/api/v1/auth/challenges" -> {
                    request.getRequestBody().readNBytes(256);
                    reply(request, 201, "{\"challengeId\":\"fixture-" + ++challenges + "\",\"nonce\":\"fixture-nonce\"}", false);
                }
                case "/api/v1/auth/provider-exchange" -> exchange(request);
                default -> problem(request, 400, "UNEXPECTED_FIXTURE_REQUEST", false);
            }
        }
    }

    private void exchange(HttpExchange request) throws IOException {
        String body = new String(request.getRequestBody().readNBytes(1024), StandardCharsets.UTF_8);
        var token = TOKEN.matcher(body);
        var challenge = CHALLENGE.matcher(body);
        if (!token.find() || !challenge.find()) {
            problem(request, 400, "UNEXPECTED_FIXTURE_REQUEST", false);
            return;
        }
        String mode = token.group(1);
        int step = exchanges.merge(mode, 1, Integer::sum);
        String expectedChallenge = "fixture-" + (step == 1 ? challenges : challenges - 1);
        if (step > 3 || !expectedChallenge.equals(challenge.group(1))) {
            problem(request, 400, "UNEXPECTED_FIXTURE_SEQUENCE", false);
            return;
        }
        System.out.println(mode + " submission " + step);
        if (step == 1) {
            switch (mode) {
                case "rejection" -> problem(request, 401, "AUTH_PROVIDER_INVALID", false);
                case "malformed" -> reply(request, 401, "{malformed", false);
                case "truncated" -> problem(request, 401, "AUTH_NONCE_MISMATCH", true);
                default -> problem(request, 401, "AUTH_NONCE_MISMATCH", false);
            }
        } else if (step == 2) {
            if (!mode.equals("disconnect")) {
                reply(request, 200, "{\"status\":\"ONBOARDING_REQUIRED\",\"flowToken\":\"restricted-fixture\"}", false);
            }
            // The disconnect fixture closes the second request without sending response headers.
        } else {
            problem(request, 401, "AUTH_CHALLENGE_INVALID_OR_EXPIRED", false);
        }
    }

    private static void problem(HttpExchange request, int status, String code, boolean truncate) throws IOException {
        reply(request, status, "{\"status\":" + status + ",\"code\":\"" + code + "\"}", truncate);
    }

    private static void reply(HttpExchange request, int status, String json, boolean truncate) throws IOException {
        request.getResponseHeaders().set("Content-Type", status >= 400 ? "application/problem+json" : "application/json");
        if (status == 401) request.getResponseHeaders().set("WWW-Authenticate", "Bearer");
        if (truncate) request.getResponseHeaders().set("Connection", "close");
        var body = json.getBytes(StandardCharsets.UTF_8);
        request.sendResponseHeaders(status, body.length);
        try (var output = request.getResponseBody()) {
            output.write(body, 0, truncate ? body.length / 2 : body.length);
        } catch (IOException failure) {
            if (!truncate) throw failure;
        }
    }
}
