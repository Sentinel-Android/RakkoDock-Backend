package dev.aditusan.rakkodock;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

@Component
final class SignalingHandler extends TextWebSocketHandler {
    private static final CloseStatus HOST_STOPPED = new CloseStatus(1001, "Host stopped");
    private final Map<String, Peer> connections = new ConcurrentHashMap<>();
    private final RoomRegistry registry;
    private final Settings settings;
    private final JsonMapper json;

    SignalingHandler(RoomRegistry registry, Settings settings, JsonMapper json) {
        this.registry = registry;
        this.settings = settings;
        this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession socket) {
        connections.put(socket.getId(), new Peer(socket));
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage message) {
        Peer peer = connections.get(socket.getId());
        if (peer == null) return;
        if (!peer.allowMessage()) {
            reject(peer, "Too many messages");
            return;
        }
        try {
            Map<?, ?> msg = json.readValue(message.getPayload(), Map.class);
            if (msg == null || !(msg.get("type") instanceof String type)) {
                reject(peer, "Invalid message");
            } else if (peer.room == null) {
                authenticate(peer, msg);
            } else {
                forward(peer, type, msg);
            }
        } catch (RuntimeException invalid) {
            reject(peer, "Invalid message");
        }
    }

    private void authenticate(Peer peer, Map<?, ?> msg) {
        if (!RoomRegistry.validId(msg.get("room"))) {
            reject(peer, "Invalid room");
            return;
        }
        switch (registry.authenticate(peer, (String) msg.get("room"), msg)) {
            case "registered" -> send(peer, Map.of("type", "registered"));
            case "ready" -> {
                peer.negotiatedIce = settings.iceFor(peer.room.iceOverride);
                send(peer, Map.of("type", "ready", "peer", peer.id,
                        "iceServers", peer.negotiatedIce, "relayOnly", peer.room.relayOnly));
            }
            case "offline" -> {
                send(peer, Map.of("type", "error", "error", "This share is offline"));
                reject(peer, "Offline");
            }
            default -> reject(peer, "Invalid credentials or host unavailable");
        }
    }

    private void forward(Peer peer, String type, Map<?, ?> msg) {
        RoomRegistry.Room room = peer.room;
        boolean host = peer == room.host;
        Map<String, Object> out = new HashMap<>();
        out.put("type", type);
        switch (type) {
            case "stop" -> {
                if (host) close(peer, new CloseStatus(1000, "Host stopped"));
                else reject(peer, "Invalid message");
                return;
            }
            case "offer", "answer" -> {
                if (host != type.equals("answer") || !(msg.get("sdp") instanceof String sdp)
                        || sdp.length() > 64000) {
                    reject(peer, "Invalid message");
                    return;
                }
                out.put("sdp", sdp);
                if (!host) out.put("iceServers", peer.negotiatedIce);
            }
            case "candidate" -> {
                if (!(msg.get("candidate") instanceof Map<?, ?> candidate)
                        || !(candidate.get("candidate") instanceof String)
                        || json.writeValueAsString(candidate).length() > 4096) {
                    reject(peer, "Invalid message");
                    return;
                }
                out.put("candidate", candidate);
            }
            case "bye" -> { /* No additional data. */ }
            default -> {
                reject(peer, "Invalid message");
                return;
            }
        }
        if (host) {
            if (msg.get("peer") instanceof String id) send(room.clients.get(id), out);
        } else {
            out.put("peer", peer.id);
            send(room.host, out);
        }
    }

    private void send(Peer peer, Map<String, ?> payload) {
        if (peer != null) write(peer, new TextMessage(json.writeValueAsString(payload)));
    }

    private void write(Peer peer, WebSocketMessage<?> message) {
        if (peer.closed) return;
        try {
            peer.socket.sendMessage(message);
        } catch (IOException | RuntimeException ex) {
            close(peer, CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    protected void handlePongMessage(WebSocketSession socket, PongMessage message) {
        Peer peer = connections.get(socket.getId());
        if (peer != null) peer.alive = true;
    }

    @Scheduled(fixedRate = 20000, initialDelay = 20000)
    void pulse() {
        for (Peer peer : connections.values()) {
            if (!peer.alive) close(peer, CloseStatus.GOING_AWAY);
            else {
                peer.alive = false;
                write(peer, new PingMessage());
            }
        }
    }

    @Scheduled(fixedDelay = 500)
    void expirePendingSockets() {
        long now = System.nanoTime();
        for (Peer peer : connections.values()) {
            if (peer.room == null && now - peer.opened >= 10_000_000_000L) {
                reject(peer, "Authentication required");
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession socket, Throwable error) {
        Peer peer = connections.get(socket.getId());
        if (peer != null) close(peer, CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
        Peer peer = connections.get(socket.getId());
        if (peer != null) detach(peer);
    }

    private void reject(Peer peer, String reason) {
        close(peer, new CloseStatus(1008, reason));
    }

    private void close(Peer peer, CloseStatus status) {
        detach(peer);
        try {
            if (peer.socket.isOpen()) peer.socket.close(status);
        } catch (IOException | IllegalStateException alreadyClosed) {
            // Session has already been removed from the registry.
        }
    }

    private void detach(Peer peer) {
        if (!connections.remove(peer.socket.getId(), peer)) return;
        List<Peer> guests = registry.remove(peer);
        if (peer.room == null) return;
        if (peer == peer.room.host) {
            for (Peer guest : guests) close(guest, HOST_STOPPED);
        } else {
            send(peer.room.host, Map.of("type", "bye", "peer", peer.id));
        }
    }

    @PreDestroy
    void shutdown() {
        for (Peer peer : connections.values()) close(peer, CloseStatus.GOING_AWAY);
    }
}
