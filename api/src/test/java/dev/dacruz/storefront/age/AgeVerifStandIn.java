package dev.dacruz.storefront.age;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A local stand-in for AgeVerif's three OAuth2 endpoints, written from
 * https://docs.ageverif.com/oauth2.html. The extra "message" field, the status
 * codes and the error names follow what their test environment answered.
 *
 * It uses only the JDK, so it also runs on its own for a browser run without an
 * AgeVerif account:
 * java -cp target/test-classes dev.dacruz.storefront.age.AgeVerifStandIn 9911
 */
public class AgeVerifStandIn implements AutoCloseable {

    public static final String CLIENT_ID = "standin-client";
    public static final String CLIENT_SECRET = "standin-secret";

    private final HttpServer server;
    private final Map<String, Grant> codes = new ConcurrentHashMap<>();
    private final Map<String, Grant> tokens = new ConcurrentHashMap<>();
    private final java.util.Set<String> spent = ConcurrentHashMap.newKeySet();

    public final AtomicInteger tokenCalls = new AtomicInteger();
    public volatile int tokenStatus = 200;
    public volatile int resourcesStatus = 200;

    public AgeVerifStandIn(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/v1/oauth2/checker", this::checker);
        server.createContext("/v1/oauth2/token", this::token);
        server.createContext("/v1/oauth2/resources", this::resources);
        server.start();
    }

    public String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    /** An authorization code for a visitor who verified this age, valid until expiresAt. */
    public String issueCode(int ageThreshold, long expiresAt, String redirectUri) {
        String code = "code-" + UUID.randomUUID();
        codes.put(code, new Grant(ageThreshold, expiresAt, redirectUri));
        return code;
    }

    private void checker(HttpExchange exchange) throws IOException {
        Map<String, String> query = form(exchange.getRequestURI().getRawQuery());
        String redirectUri = query.get("redirect_uri");
        if (!CLIENT_ID.equals(query.get("client_id")) || redirectUri == null) {
            json(exchange, 400, error("invalid_request", "Unknown client or redirect_uri"));
            return;
        }
        String state = encode(query.getOrDefault("state", ""));
        String code = issueCode(18, Instant.now().getEpochSecond() + 3600, redirectUri);
        String page = "<!doctype html><title>AgeVerif stand-in</title><h1>AgeVerif stand-in</h1>"
                + "<p>Local test page. No age is checked here.</p>"
                + "<p><a href=\"" + redirectUri + "?code=" + code + "&amp;state=" + state + "\">Confirm</a></p>"
                + "<p><a href=\"" + redirectUri + "?error=access_denied&amp;state=" + state + "\">Cancel</a></p>";
        send(exchange, 200, "text/html; charset=utf-8", page);
    }

    private void token(HttpExchange exchange) throws IOException {
        tokenCalls.incrementAndGet();
        Map<String, String> body = form(
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        if (tokenStatus != 200) {
            json(exchange, tokenStatus, error("server_error", "Stand-in failure"));
            return;
        }
        String basic = "Basic " + Base64.getEncoder()
                .encodeToString((CLIENT_ID + ":" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
        if (!basic.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            json(exchange, 401, error("invalid_client", "Invalid client_secret"));
            return;
        }
        String code = body.getOrDefault("code", "");
        if (spent.contains(code)) {
            json(exchange, 400, error("invalid_grant", "Invalid Code"));
            return;
        }
        Grant grant = codes.get(code);
        if (grant == null || !"authorization_code".equals(body.get("grant_type"))
                || !grant.redirectUri().equals(body.get("redirect_uri"))) {
            json(exchange, 400, error("invalid_request", "Invalid code"));
            return;
        }
        codes.remove(code);
        spent.add(code);
        String accessToken = "token-" + UUID.randomUUID();
        tokens.put(accessToken, grant);
        json(exchange, 200, "{\"message\":\"OK\",\"token_type\":\"Bearer\",\"access_token\":\"" + accessToken
                + "\",\"expires_in\":3600,\"expires_at\":" + (Instant.now().getEpochSecond() + 3600) + "}");
    }

    private void resources(HttpExchange exchange) throws IOException {
        if (resourcesStatus != 200) {
            json(exchange, resourcesStatus, error("server_error", "Stand-in failure"));
            return;
        }
        String header = exchange.getRequestHeaders().getFirst("Authorization");
        Grant grant = header == null ? null : tokens.get(header.replaceFirst("^Bearer ", ""));
        if (grant == null) {
            json(exchange, 400, error("invalid_token", "Token is invalid or expired"));
            return;
        }
        json(exchange, 200, "{\"message\":\"OK\",\"resources\":{\"verified\":true,\"uid\":\"standin-visitor\","
                + "\"country\":\"PH\",\"country_subdivision\":null,\"assurance_level\":\"NONE\","
                + "\"age_threshold\":" + grant.ageThreshold() + ",\"reused\":false,\"expires_at\":" + grant.expiresAt()
                + ",\"expires_in\":" + (grant.expiresAt() - Instant.now().getEpochSecond()) + "}}");
    }

    private static String error(String error, String description) {
        return "{\"message\":\"" + description + "\",\"error_description\":\"" + description
                + "\",\"error\":\"" + error + "\"}";
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        send(exchange, status, "application/json", body);
    }

    private static void send(HttpExchange exchange, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static Map<String, String> form(String encoded) {
        Map<String, String> values = new HashMap<>();
        if (encoded == null || encoded.isEmpty()) {
            return values;
        }
        for (String pair : encoded.split("&")) {
            String[] parts = pair.split("=", 2);
            values.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "");
        }
        return values;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 9911;
        AgeVerifStandIn standIn = new AgeVerifStandIn(port);
        System.out.println("AgeVerif stand-in on " + standIn.url("/v1/oauth2/checker"));
    }

    private record Grant(int ageThreshold, long expiresAt, String redirectUri) {
    }
}
