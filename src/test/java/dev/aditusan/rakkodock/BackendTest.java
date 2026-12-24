package dev.aditusan.rakkodock;

import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class BackendTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String TOKEN = Secrets.token(32);
    private static final String KEY = Secrets.token(24);
    private static final String ORIGIN = "https://example.invalid";
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    private static ConfigurableApplicationContext context;
    private static URI base;

    @BeforeAll
    static void start() {
        context = SpringApplication.run(RakkoDockApplication.class, "--server.port=0",
                "--server.address=127.0.0.1", "--PUBLIC_ORIGIN=" + ORIGIN, "--HOST_API_TOKEN=" + TOKEN,
                "--ICE_SERVERS_JSON=[]", "--TURN_URLS=", "--TURN_SHARED_SECRET=", "--MAX_ROOMS=100");
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        base = URI.create("http://127.0.0.1:" + port);
    }

    @AfterAll
    static void stop() {
        HTTP.close();
        if (context != null) context.close();
    }

    private static HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(5));
    }

    private static HttpResponse<String> send(HttpRequest.Builder req) throws Exception {
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> publish(String name, Map<String, ?> extra) throws Exception {
        var body = new HashMap<String, Object>(extra);
        body.put("room", name);
        body.put("key", KEY);
        return send(request("/api/rooms").header("Authorization", "Bearer " + TOKEN)
                .header("Origin", "http://127.0.0.1:41234").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))));
    }

    @Test
    void unchangedWebAssets() throws Exception {
        var lines = Files.readAllLines(Path.of("UI-SHA256.txt"));
        assertEquals(5, lines.size());
        for (var line : lines) {
            String[] entry = line.split("  ");
            String path = entry[1].equals("index.html") ? "/" : "/" + entry[1];
            var response = HTTP.send(request(path).build(), HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, response.statusCode());
            assertEquals(entry[0], HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(response.body())));
            assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
            assertTrue(response.headers().firstValue("Content-Security-Policy").orElseThrow()
                    .contains("wss://example.invalid"));
        }
        for (String path : List.of("/.env", "/api/list", "/application.properties", "/pom.xml")) {
            assertEquals(404, send(request(path)).statusCode());
        }
    }

    @Test
    void publicationAndOrigins() throws Exception {
        assertEquals("{\"ok\":true}", send(request("/health")).body());
        assertEquals(403, send(request("/health").header("Origin", "https://elsewhere.invalid")).statusCode());
        assertEquals(204, send(request("/api/rooms").header("Origin", "http://localhost:41000")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())).statusCode());
        assertEquals(401, send(request("/api/rooms").POST(HttpRequest.BodyPublishers.noBody())).statusCode());
        assertEquals(400, publish("short", Map.of()).statusCode());
        assertEquals(400, publish("room0001", Map.of("iceServers", List.of(Map.of("urls","https://invalid")))).statusCode());
        assertEquals(400, publish("room0002", Map.of("relayOnly",true)).statusCode());
        assertEquals(201, publish("room0003", Map.of("relayOnly", true,
                "iceServers", List.of(Map.of("urls", List.of("turn:relay.invalid:3478"))))).statusCode());
        assertEquals(409, publish("room0003", Map.of()).statusCode());
    }

    @Test
    void websocketRejectsOtherOrigins() {
        CompletionException failure = assertThrows(CompletionException.class, () -> new Socket("https://elsewhere.invalid"));
        var cause = assertInstanceOf(WebSocketHandshakeException.class, failure.getCause());
        assertEquals(403, cause.getResponse().statusCode());
    }

    @Test
    void exchangeAndCleanup() throws Exception {
        String room = Secrets.token(12);
        var ice = List.of(Map.of("urls", "stun:stun.invalid:3478"));
        var response = publish(room, Map.of("iceServers", ice));
        var data = JSON.readValue(response.body(), Map.class);
        assertEquals(201, response.statusCode());
        try (var host = new Socket("http://127.0.0.1:49152");
             var bad = new Socket(ORIGIN); var guest = new Socket(ORIGIN)) {
            host.send(Map.of("type", "host", "room", room, "ticket", data.get("ticket")));
            assertEquals("registered", host.next().get("type"));
            bad.send(Map.of("type", "join", "room", room, "key", "wrong"));
            assertEquals(1008, bad.closed.get(5, TimeUnit.SECONDS));
            guest.send(Map.of("type", "join", "room", room, "key", KEY));
            var ready = guest.next();
            assertEquals("ready", ready.get("type"));
            assertEquals(ice, ready.get("iceServers"));
            Object peer = ready.get("peer");
            guest.send(Map.of("type", "offer", "sdp", "offer-data", "peer", "ignored"));
            assertEquals(Map.of("type","offer","sdp","offer-data","peer",peer,"iceServers",ice), host.next());
            host.send(Map.of("type", "answer", "peer", peer, "sdp", "answer-data"));
            assertEquals(Map.of("type", "answer", "sdp", "answer-data"), guest.next());
            var candidate = Map.of("candidate","candidate:1", "sdpMLineIndex", 0);
            guest.send(Map.of("type", "candidate", "candidate", candidate));
            assertEquals(candidate, host.next().get("candidate"));
            host.send(Map.of("type", "stop"));
            assertEquals(1001, guest.closed.get(5, TimeUnit.SECONDS));
            assertEquals(201, publish(room, Map.of()).statusCode());
        }
    }

    @Test
    void guestCannotAnswer() throws Exception {
        String room = Secrets.token(12);
        Object ticket = JSON.readValue(publish(room, Map.of()).body(), Map.class).get("ticket");
        try (var host = new Socket(ORIGIN); var guest = new Socket(ORIGIN)) {
            host.send(Map.of("type","host","ticket",ticket,"room",room));
            host.next();
            guest.send(Map.of("type","join","key",KEY,"room",room));
            Object peer = guest.next().get("peer");
            guest.send(Map.of("type","answer","sdp","invalid"));
            assertEquals(1008, guest.closed.get(5, TimeUnit.SECONDS));
            assertEquals(Map.of("type","bye","peer",peer), host.next());
        }
    }

    private static class Socket implements WebSocket.Listener, AutoCloseable {
        final WebSocket socket;
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final StringBuilder text = new StringBuilder();

        Socket(String origin) {
            socket = HTTP.newWebSocketBuilder().header("Origin", origin)
                    .buildAsync(URI.create("ws://" + base.getAuthority() + "/signal"), this).join();
        }

        void send(Map<String, ?> message) {
            socket.sendText(JSON.writeValueAsString(message), true).join();
        }

        Map<?, ?> next() throws Exception {
            String raw = messages.poll(5, TimeUnit.SECONDS);
            assertNotNull(raw, "Missing signaling message");
            return JSON.readValue(raw, Map.class);
        }

        public CompletionStage<?> onText(WebSocket ws, CharSequence part, boolean last) {
            text.append(part);
            if (last) {
                messages.add(text.toString());
                text.setLength(0);
            }
            ws.request(1);
            return null;
        }

        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            closed.complete(code);
            return null;
        }

        public void close() { socket.abort(); }
    }
}
