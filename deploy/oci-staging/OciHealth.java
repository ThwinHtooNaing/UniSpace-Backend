import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Pattern;

public final class OciHealth {
    private static final Pattern EXPECTED = Pattern.compile("\"code\"\\s*:\\s*\"AUTHENTICATION_REQUIRED\"");

    public static void main(String[] args) {
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/api/v1/me/profile"))
                    .timeout(Duration.ofSeconds(3)).GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401 && EXPECTED.matcher(response.body()).find()) return;
        } catch (Exception unavailable) {
            // A health failure carries no response text or credential evidence.
        }
        System.exit(1);
    }
}
