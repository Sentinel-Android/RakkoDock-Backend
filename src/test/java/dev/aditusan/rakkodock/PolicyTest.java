package dev.aditusan.rakkodock;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class PolicyTest {
    private static Settings settings(Map<String, Object> overrides) {
        var env = new StandardEnvironment();
        var props = new HashMap<String, Object>(Map.of(
                "HOST_API_TOKEN", Secrets.token(32), "MAX_ROOMS", "1", "PUBLIC_ORIGIN", "",
                "ICE_SERVERS_JSON", "[{\"urls\":\"stun:example.invalid:3478\"}]",
                "TURN_URLS", "", "TURN_SHARED_SECRET", "", "TURN_CREDENTIAL_TTL", "7200"));
        props.putAll(overrides);
        env.getPropertySources().addFirst(new MapPropertySource("fixture", props));
        return new Settings(env, new JsonMapper());
    }

    @Test
    void invalidConfigurationFailsAtStartup() {
        assertThrows(IllegalArgumentException.class, () -> settings(Map.of("HOST_API_TOKEN", "")));
        assertThrows(IllegalArgumentException.class, () -> settings(Map.of("PUBLIC_ORIGIN", "https://example.org/")));
        assertThrows(IllegalArgumentException.class, () -> settings(Map.of("ICE_SERVERS_JSON", "[{}]")));
        assertFalse(Settings.loopback("https://localhost.example.org"));
        assertTrue(Settings.loopback("http://[::1]:9000"));
    }

    @Test
    void turnCredentialsAreTemporaryAndUnique() {
        String secret = Secrets.token(32);
        var settings = settings(Map.of("TURN_URLS", "turn:relay.invalid:3478,turns:relay.invalid:5349",
                "TURN_SHARED_SECRET", secret));
        var servers = settings.iceFor(List.of());
        assertEquals(2, servers.size());
        assertTrue(Settings.hasTurn(servers));
        assertFalse(servers.toString().contains(secret));
        var relay = (Map<?, ?>) servers.getLast();
        String username = relay.get("username").toString();
        assertTrue(username.matches("[0-9]+:[0-9a-f]{16}"));
        assertEquals(Secrets.turnCredential(secret, username), relay.get("credential"));
        assertNotEquals(servers, settings.iceFor(List.of()));
    }

    @Test
    void limitsRoomCountAndConnectionRate() {
        var settings = settings(Map.of());
        var rooms = new RoomRegistry(settings);
        assertEquals(201, rooms.reserve("firstroom", Secrets.token(24), Secrets.token(32), List.of(), false));
        assertEquals(503, rooms.reserve("otherroom", Secrets.token(24), Secrets.token(32), List.of(), false));
        var policy = new RequestPolicy(settings);
        for (int i = 0; i < 40; i++) assertTrue(policy.allowUpgrade("local", 100));
        assertFalse(policy.allowUpgrade("local", 200));
        assertTrue(policy.allowUpgrade("other", 200));
        assertTrue(policy.allowUpgrade("local", 60100));
    }
}
