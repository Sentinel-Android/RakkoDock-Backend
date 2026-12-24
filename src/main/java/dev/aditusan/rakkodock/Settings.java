package dev.aditusan.rakkodock;

import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
final class Settings {
    private static final Pattern ICE = Pattern.compile("(?i)^(stun|stuns|turn|turns):[^\\s/]+$");
    final int maxRooms;
    final String publicOrigin;
    private final byte[] authorization;
    private final List<?> defaultIce;
    private final List<String> turnUrls;
    private final String turnSecret;
    private final int ttl;

    Settings(Environment env, JsonMapper json) {
        String token = env.getProperty("HOST_API_TOKEN", "");
        if (token.length() < 24) throw new IllegalArgumentException("HOST_API_TOKEN needs at least 24 characters");
        authorization = Secrets.hash("Bearer " + token);
        publicOrigin = env.getProperty("PUBLIC_ORIGIN", "");
        if (!publicOrigin.isEmpty() && !validOrigin(publicOrigin)) {
            throw new IllegalArgumentException("PUBLIC_ORIGIN must be an HTTP(S) origin without a trailing slash");
        }
        maxRooms = env.getProperty("MAX_ROOMS", Integer.class, 100);
        if (maxRooms < 1) throw new IllegalArgumentException("MAX_ROOMS must be positive");
        try {
            defaultIce = validateIce(json.readValue(env.getProperty("ICE_SERVERS_JSON", "[]"), Object.class));
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Invalid ICE_SERVERS_JSON");
        }
        turnUrls = Arrays.stream(env.getProperty("TURN_URLS", "").split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
        turnSecret = env.getProperty("TURN_SHARED_SECRET", "");
        ttl = Math.clamp(env.getProperty("TURN_CREDENTIAL_TTL", Integer.class, 7200).longValue(), 300, 86400);
        if (!turnUrls.isEmpty() && !turnSecret.isEmpty()) {
            if (!turnUrls.stream().allMatch(url -> ICE.matcher(url).matches() && isTurn(url))) {
                throw new IllegalArgumentException("Invalid TURN_URLS");
            }
            if (defaultIce.size() == 16) throw new IllegalArgumentException("Leave one ICE slot for TURN");
        }
    }

    boolean authorized(String header) {
        return Secrets.matches(authorization, header);
    }

    static boolean validOrigin(String value) {
        try {
            URI uri = URI.create(value);
            return ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getPort() <= 65535 && value.equals(uri.getScheme() + "://" + uri.getRawAuthority());
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    static boolean loopback(String origin) {
        return validOrigin(origin) && Set.of("127.0.0.1", "localhost", "[::1]").contains(URI.create(origin).getHost());
    }

    private static List<?> urls(Object server) {
        if (!(server instanceof Map<?, ?> map)) return List.of();
        Object value = map.get("urls");
        if (value instanceof String url) return List.of(url);
        return value instanceof List<?> list ? list : List.of();
    }

    static List<?> validateIce(Object value) {
        if (!(value instanceof List<?> list) || list.size() > 16) throw new IllegalArgumentException();
        for (Object server : list) {
            List<?> urls = urls(server);
            if (urls.isEmpty() || !urls.stream().allMatch(u -> u instanceof String s && ICE.matcher(s).matches())) {
                throw new IllegalArgumentException();
            }
        }
        return list;
    }

    private static boolean isTurn(String url) {
        return url.regionMatches(true, 0, "turn:", 0, 5) || url.regionMatches(true, 0, "turns:", 0, 6);
    }

    static boolean hasTurn(List<?> servers) {
        return servers.stream().flatMap(s -> urls(s).stream()).anyMatch(u -> isTurn((String) u));
    }

    List<?> iceFor(List<?> override) {
        List<Object> result = new ArrayList<>(override.isEmpty() ? defaultIce : override);
        if (!turnUrls.isEmpty() && !turnSecret.isEmpty()) {
            String username = (Instant.now().getEpochSecond() + ttl) + ":" + HexFormat.of().formatHex(Secrets.randomBytes(8));
            result.add(Map.of("urls", turnUrls, "username", username,
                    "credential", Secrets.turnCredential(turnSecret, username)));
        }
        return validateIce(result);
    }
}
