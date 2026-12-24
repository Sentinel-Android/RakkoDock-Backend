package dev.aditusan.rakkodock;

import java.io.IOException;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@RestController
final class BrowserController {
    private final Settings settings;
    private final RoomRegistry rooms;
    private final JsonMapper json;

    BrowserController(Settings settings, RoomRegistry rooms, JsonMapper json) {
        this.settings = settings;
        this.rooms = rooms;
        this.json = json;
    }

    @GetMapping({"/", "/index.html", "/style.css", "/logo.png", "/client.js", "/download-worker.js"})
    ResponseEntity<byte[]> asset(HttpServletRequest req) throws IOException {
        String path = req.getServletPath();
        String file = switch (path) {
            case "/style.css", "/logo.png", "/client.js", "/download-worker.js" -> path.substring(1);
            default -> "index.html";
        };
        String type = switch (file) {
            case "style.css" -> "text/css";
            case "logo.png" -> "image/png";
            case "index.html" -> "text/html; charset=utf-8";
            default -> "text/javascript";
        };
        return ResponseEntity.ok().header("Content-Type", type)
                .body(new ClassPathResource("static/" + file).getContentAsByteArray());
    }

    @GetMapping("/health")
    Map<String, Boolean> health() { return Map.of("ok", true); }

    private static ResponseEntity<?> error(int status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }

    @PostMapping("/api/rooms")
    ResponseEntity<?> publish(HttpServletRequest req) throws IOException {
        if (!settings.authorized(req.getHeader("Authorization"))) return error(401, "Invalid host API key");
        byte[] body = req.getInputStream().readNBytes(65537);
        if (body.length > 65536) return error(400, "Request too large");
        Map<?, ?> request;
        try {
            request = json.readValue(body, Map.class);
        } catch (RuntimeException malformed) {
            return error(400, "Invalid request or server configuration");
        }
        if (request == null || !RoomRegistry.validId(request.get("room"))
                || !(request.get("key") instanceof String key) || key.length() < 24 || key.length() > 200) {
            return error(400, "Invalid room or ICE settings");
        }
        String id = (String) request.get("room");
        boolean relay = Boolean.TRUE.equals(request.get("relayOnly"));
        List<?> override, servers;
        try {
            override = Settings.validateIce(Objects.requireNonNullElse(request.get("iceServers"), List.of()));
            servers = settings.iceFor(override);
        } catch (IllegalArgumentException ex) {
            return error(400, "Invalid room or ICE settings");
        }
        if (relay && !Settings.hasTurn(servers)) return error(400, "Relay-only mode requires a TURN server");
        String ticket = Secrets.token(32);
        return switch (rooms.reserve(id, key, ticket, override, relay)) {
            case 409 -> error(409, "Share ID is already online");
            case 503 -> error(503, "Server is at capacity");
            default -> ResponseEntity.status(201).body(Map.of("room", id, "ticket", ticket, "iceServers", servers));
        };
    }
}
