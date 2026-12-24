package dev.aditusan.rakkodock;

import java.util.List;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

final class Peer {
    final String id = Secrets.token(12);
    final WebSocketSession socket;
    final long opened = System.nanoTime();
    volatile RoomRegistry.Room room;
    volatile boolean closed;
    volatile boolean alive = true;
    private long window = opened;
    private int messages;
    List<?> negotiatedIce = List.of();

    Peer(WebSocketSession raw) {
        raw.setTextMessageSizeLimit(70000);
        raw.setBinaryMessageSizeLimit(70000);
        socket = new ConcurrentWebSocketSessionDecorator(raw, 5000, 256 * 1024);
    }

    boolean allowMessage() {
        long now = System.nanoTime();
        if (now - window >= 10_000_000_000L) {
            messages = 0;
            window = now;
        }
        return ++messages <= 300;
    }
}
