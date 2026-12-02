package ac.trapaholics.grimescalation;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

public final class UsherClient implements AutoCloseable {

    static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final URI url;
    private final String token;
    private final Logger logger;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GrimEscalation-usher");
        t.setDaemon(true);
        return t;
    });

    public UsherClient(String url, String token, Logger logger) {
        this.url = URI.create(url);
        this.token = token;
        this.logger = logger;
    }

    public boolean enabled() {
        return !token.isEmpty();
    }

    static String body(String content) {
        JsonObject o = new JsonObject();
        o.addProperty("content", content);
        return o.toString();
    }

    public CompletableFuture<Void> post(String content) {
        if (!enabled()) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> send(content), executor);
    }

    private void send(String content) {
        try {
            HttpRequest request = HttpRequest.newBuilder(url)
                    .timeout(TIMEOUT)
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body(content)))
                    .build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                logger.warning("usher alert failed: HTTP " + status);
            }
        } catch (IOException | RuntimeException e) {
            logger.warning("usher alert failed: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warning("usher alert interrupted");
        }
    }

    boolean isHttpTerminated() {
        return http.isTerminated();
    }

    @Override
    public void close() {
        executor.shutdown();
        boolean terminated = false;
        try {
            terminated = executor.awaitTermination(TIMEOUT.toSeconds() + 1, TimeUnit.SECONDS);
            if (!terminated) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        if (terminated) {
            http.close();
        } else {
            http.shutdownNow();
        }
    }
}
