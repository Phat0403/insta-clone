package dev.instaclone.api.telemetry;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

/**
 * Stands in for the collector in tests: accepts OTLP/HTTP exports ({@code /v1/traces},
 * {@code /v1/metrics}) and keeps their bodies. Protobuf stores strings as plain UTF-8, so a test can
 * look for a metric name or attribute in the raw bytes without decoding.
 */
final class OtlpReceiver {

    private final HttpServer server;
    private final Map<String, List<String>> bodies = new ConcurrentHashMap<>();

    private OtlpReceiver() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::receive);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    static OtlpReceiver start() {
        return new OtlpReceiver();
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    /** Whether any export to {@code path} so far contains {@code text}. */
    boolean received(String path, String text) {
        return bodies.getOrDefault(path, List.of()).stream().anyMatch(body -> body.contains(text));
    }

    /** Whether any export to any path contains {@code text}. */
    boolean receivedAnywhere(String text) {
        return bodies.values().stream().flatMap(List::stream).anyMatch(body -> body.contains(text));
    }

    private void receive(HttpExchange exchange) throws IOException {
        try (exchange; InputStream raw = exchange.getRequestBody()) {
            InputStream body = "gzip".equalsIgnoreCase(exchange.getRequestHeaders().getFirst("Content-Encoding"))
                    ? new GZIPInputStream(raw)
                    : raw;
            // ISO-8859-1 maps every byte to one char, so ASCII text in the protobuf stays searchable.
            String text = new String(body.readAllBytes(), StandardCharsets.ISO_8859_1);
            bodies.computeIfAbsent(exchange.getRequestURI().getPath(), path -> new CopyOnWriteArrayList<>()).add(text);
            exchange.getResponseHeaders().add("Content-Type", "application/x-protobuf");
            // An empty body is a valid (empty) export response.
            exchange.sendResponseHeaders(200, -1);
        }
    }
}
