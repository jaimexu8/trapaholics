package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UsherClientTest {

    private record Received(String auth, String contentType, String body) {
    }

    private HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private volatile int status = 204;

    @BeforeEach
    void start() throws IOException {
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord r) {
                if (r.getLevel().intValue() >= Level.WARNING.intValue()) {
                    synchronized (warnings) {
                        warnings.add(r.getMessage());
                    }
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/alert", ex -> {
            received.add(new Received(ex.getRequestHeaders().getFirst("Authorization"),
                    ex.getRequestHeaders().getFirst("Content-Type"),
                    new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            ex.sendResponseHeaders(status, -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/alert";
    }

    @Test
    void postsJsonWithBearerToken() throws Exception {
        try (UsherClient client = new UsherClient(url(), "secret-token", logger)) {
            client.post("hello **world**").get(10, TimeUnit.SECONDS);
        }
        assertEquals(1, received.size());
        assertEquals("Bearer secret-token", received.get(0).auth());
        assertEquals("application/json", received.get(0).contentType());
        assertEquals("hello **world**", JsonParser.parseString(received.get(0).body()).getAsJsonObject().get("content").getAsString());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void preservesOrderAcrossMessages() throws Exception {
        try (UsherClient client = new UsherClient(url(), "t", logger)) {
            for (int i = 0; i < 20; i++) {
                client.post("m" + i);
            }
        }
        assertEquals(20, received.size());
        for (int i = 0; i < 20; i++) {
            assertTrue(received.get(i).body().contains("\"m" + i + "\""), received.get(i).body());
        }
    }

    @Test
    void warnsOnNon2xxAndDoesNotRetry() throws Exception {
        status = 401;
        try (UsherClient client = new UsherClient(url(), "bad", logger)) {
            client.post("x").get(10, TimeUnit.SECONDS);
        }
        assertEquals(1, received.size());
        assertEquals(List.of("usher alert failed: HTTP 401"), warnings);
    }

    @Test
    void warnsOnConnectionFailureWithoutThrowing() throws Exception {
        int port = server.getAddress().getPort();
        server.stop(0);
        try (UsherClient client = new UsherClient("http://127.0.0.1:" + port + "/alert", "t", logger)) {
            client.post("x").get(10, TimeUnit.SECONDS);
        }
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).startsWith("usher alert failed: "), warnings.get(0));
    }

    @Test
    void emptyTokenSkipsPosting() throws Exception {
        try (UsherClient client = new UsherClient(url(), "", logger)) {
            assertFalse(client.enabled());
            client.post("x").get(10, TimeUnit.SECONDS);
        }
        assertTrue(received.isEmpty());
    }

    @Test
    void jsonBodyEscapesSpecialCharacters() {
        String content = "line1\nline2 \"quoted\" back\\slash <t:1:f> `code` \t tab \u0001 \u00e9 \ud83d\ude00";
        String body = UsherClient.body(content);
        assertFalse(body.contains("\n"));
        assertTrue(body.contains("\\n"));
        assertTrue(body.contains("\\\"quoted\\\""));
        assertTrue(body.contains("back\\\\slash"));
        assertEquals(content, JsonParser.parseString(body).getAsJsonObject().get("content").getAsString());
    }

    @Test
    void bodyHasOnlyContentField() {
        assertEquals("{\"content\":\"a\"}", UsherClient.body("a"));
    }

    @Test
    void warnsOnRuntimeExceptionWithoutThrowing() throws Exception {
        try (UsherClient client = new UsherClient("ftp://127.0.0.1/alert", "t", logger)) {
            client.post("x").get(10, TimeUnit.SECONDS);
        }
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).startsWith("usher alert failed: "), warnings.get(0));
    }

    @Test
    void closeShutsDownHttpClient() throws Exception {
        UsherClient client = new UsherClient(url(), "secret-token", logger);
        client.post("ping").get(10, TimeUnit.SECONDS);
        client.close();
        assertTrue(client.isHttpTerminated());
    }
}
