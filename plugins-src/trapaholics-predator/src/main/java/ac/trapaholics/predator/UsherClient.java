package ac.trapaholics.predator;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.logging.Logger;

final class UsherClient implements AutoCloseable {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final URI url;
    private final String token;
    private final Logger logger;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    UsherClient(String url, String token, Logger logger) {
        this.url = URI.create(url);
        this.token = token;
        this.logger = logger;
    }

    boolean enabled() {
        return !token.isEmpty();
    }

    static String body(String content) {
        JsonObject o = new JsonObject();
        o.addProperty("content", content);
        return o.toString();
    }

    boolean send(String content) {
        try {
            HttpRequest request = HttpRequest.newBuilder(url)
                    .timeout(TIMEOUT)
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body(content)))
                    .build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status < 200 || status >= 300) {
                logger.warning("usher report failed: HTTP " + status);
                return false;
            }
            return true;
        } catch (IOException | RuntimeException e) {
            logger.warning("usher report failed: " + e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warning("usher report interrupted");
            return false;
        }
    }

    @Override
    public void close() {
        http.shutdownNow();
    }
}
