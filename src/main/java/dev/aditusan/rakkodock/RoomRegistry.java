package dev.aditusan.rakkodock;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
final class RoomRegistry {
    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_-]{8,64}");
    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final int capacity;

    RoomRegistry(Settings settings) { capacity = settings.maxRooms; }

    static boolean validId(Object id) {
        return id instanceof String text && ID.matcher(text).matches();
    }

    // Registration, peer membership and retirement are atomic. Never do socket I/O under this lock.
    synchronized int reserve(String id, String key, String ticket, List<?> ice, boolean relayOnly) {
        if (rooms.containsKey(id)) return 409;
        if (rooms.size() >= capacity) return 503;
        rooms.put(id, new Room(id, key, ticket, ice, relayOnly));
        return 201;
    }

    synchronized String authenticate(Peer peer, String id, Map<?, ?> message) {
        Room room = rooms.get(id);
        if (room == null) return "offline";
        if (peer.closed || peer.room != null) return "denied";
        if ("host".equals(message.get("type")) && room.host == null
                && Secrets.matches(room.ticketHash, message.get("ticket"))) {
            room.host = peer;
            peer.room = room;
            return "registered";
        }
        if ("join".equals(message.get("type")) && room.host != null && room.clients.size() < 4
                && Secrets.matches(room.keyHash, message.get("key"))) {
            room.clients.put(peer.id, peer);
            peer.room = room;
            return "ready";
        }
        return "denied";
    }

    synchronized List<Peer> remove(Peer peer) {
        peer.closed = true;
        Room room = peer.room;
        if (room == null || rooms.get(room.id) != room) return List.of();
        if (peer == room.host) {
            rooms.remove(room.id);
            List<Peer> clients = List.copyOf(room.clients.values());
            room.clients.clear();
            return clients;
        }
        room.clients.remove(peer.id);
        return List.of();
    }

    @Scheduled(fixedDelay = 500)
    synchronized void expire() {
        long now = System.nanoTime();
        rooms.values().removeIf(room -> room.host == null && now - room.created >= 20_000_000_000L);
    }

    static final class Room {
        final String id;
        final byte[] ticketHash;
        final byte[] keyHash;
        final List<?> iceOverride;
        final boolean relayOnly;
        final long created = System.nanoTime();
        final Map<String, Peer> clients = new ConcurrentHashMap<>();
        volatile Peer host;

        Room(String id, String key, String ticket, List<?> iceOverride, boolean relayOnly) {
            this.id = id;
            this.keyHash = Secrets.hash(key);
            this.ticketHash = Secrets.hash(ticket);
            this.iceOverride = iceOverride;
            this.relayOnly = relayOnly;
        }
    }
}
