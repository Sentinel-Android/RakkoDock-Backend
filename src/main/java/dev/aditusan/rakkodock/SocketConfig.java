package dev.aditusan.rakkodock;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.*;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
class SocketConfig implements WebSocketConfigurer {
    private final SignalingHandler handler;

    SocketConfig(SignalingHandler handler) { this.handler = handler; }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // RequestPolicy verifies Origin before upgrade, including the app's ephemeral loopback WebView.
        registry.addHandler(handler, "/signal").setAllowedOrigins("*");
    }
}
