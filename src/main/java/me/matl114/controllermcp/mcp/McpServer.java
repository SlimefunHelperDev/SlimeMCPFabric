package me.matl114.controllermcp.mcp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import me.matl114.controllermcp.ControllerMcpClient;
import me.matl114.controllermcp.McpConfig;

/**
 * Minimal MCP server over the Streamable HTTP transport (JSON responses, no server-initiated SSE).
 *
 * <p>Implements {@code initialize}, {@code ping}, {@code tools/list} and {@code tools/call}. Requests are
 * handled on a small worker pool; tools hop to the client thread themselves.
 */
public final class McpServer {
    /**
     * slime-mcp protocol number implemented by this server (see slime-mcp-protocol/PROTOCOL_VERSION). Bump it
     * together with the protocol document whenever the tool interface changes. Reported as
     * {@code _meta["slime-mcp/protocol"]} in the initialize and tools/list results.
     */
    public static final int SLIME_MCP_PROTOCOL = 3;

    public static final String PROTOCOL_META_KEY = "slime-mcp/protocol";

    public static final List<String> SUPPORTED_PROTOCOL_VERSIONS =
            List.of("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05");
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;

    private final McpConfig config;
    private final String serverVersion;
    private final Map<String, McpTool> tools = new LinkedHashMap<>();
    private final Set<String> sessions = ConcurrentHashMap.newKeySet();
    private HttpServer http;
    private ExecutorService executor;

    public McpServer(McpConfig config, String serverVersion) {
        this.config = config;
        this.serverVersion = serverVersion;
    }

    public void register(McpTool tool) {
        tools.put(tool.name(), tool);
    }

    public void start() throws IOException {
        InetAddress address = InetAddress.getByName(config.host);
        if (!address.isLoopbackAddress() && !config.allowNonLoopbackBind) {
            throw new IOException("Refusing to bind MCP server to non-loopback address " + config.host
                    + " (set allowNonLoopbackBind=true and authToken to override)");
        }
        try {
            http = HttpServer.create(new InetSocketAddress(address, config.port), 32);
        } catch (BindException e) {
            throw new IOException("MCP port " + config.port + " on " + config.host + " is already in use", e);
        }
        AtomicInteger n = new AtomicInteger();
        executor = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "controller-mcp-http-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        http.setExecutor(executor);
        http.createContext(config.path, this::handle);
        http.start();
    }

    public void stop() {
        if (http != null) {
            http.stop(0);
            http = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            try {
                executor.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            executor = null;
        }
        sessions.clear();
    }

    public String endpoint() {
        return "http://" + config.host + ":" + config.port + config.path;
    }

    // ---------------------------------------------------------------- HTTP

    private void handle(HttpExchange ex) throws IOException {
        try {
            if (!ex.getRequestURI().getPath().equals(config.path)) {
                sendPlain(ex, 404, "Not found");
                return;
            }
            String denied = checkAccess(ex);
            if (denied != null) {
                sendPlain(ex, 403, denied);
                return;
            }
            switch (ex.getRequestMethod().toUpperCase(Locale.ROOT)) {
                case "POST" -> handlePost(ex);
                case "DELETE" -> {
                    String sid = ex.getRequestHeaders().getFirst("Mcp-Session-Id");
                    if (sid != null) sessions.remove(sid);
                    sendPlain(ex, 200, "");
                }
                case "OPTIONS" -> {
                    ex.getResponseHeaders().add("Allow", "POST, DELETE, OPTIONS");
                    sendPlain(ex, 204, "");
                }
                default -> {
                    // GET would open a server->client SSE stream, which this server does not offer.
                    ex.getResponseHeaders().add("Allow", "POST, DELETE");
                    sendPlain(ex, 405, "Method not allowed");
                }
            }
        } catch (Throwable t) {
            ControllerMcpClient.LOGGER.error("[controller-mcp] HTTP handler failure", t);
            try {
                sendPlain(ex, 500, "Internal error: " + t);
            } catch (IOException ignored) {
                // response already started
            }
        } finally {
            ex.close();
        }
    }

    /** DNS-rebinding and local-request protection: Host/Origin validation and optional bearer token. */
    private String checkAccess(HttpExchange ex) {
        String host = ex.getRequestHeaders().getFirst("Host");
        if (host != null && !config.allowNonLoopbackBind) {
            String hostname = stripPort(host).toLowerCase(Locale.ROOT);
            if (!LOOPBACK_HOSTS.contains(hostname) && !hostname.equalsIgnoreCase(config.host)) {
                return "Host header not allowed: " + host;
            }
        }
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (origin != null && !origin.equals("null") && !config.allowedOrigins.contains(origin)) {
            try {
                String oh = URI.create(origin).getHost();
                if (oh == null || !LOOPBACK_HOSTS.contains(oh.toLowerCase(Locale.ROOT))) {
                    return "Origin not allowed: " + origin;
                }
            } catch (IllegalArgumentException e) {
                return "Malformed Origin: " + origin;
            }
        }
        if (config.authToken != null && !config.authToken.isEmpty()) {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (auth == null || !auth.equals("Bearer " + config.authToken)) {
                return "Missing or invalid bearer token";
            }
        }
        return null;
    }

    private static String stripPort(String host) {
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            return end > 0 ? host.substring(0, end + 1) : host;
        }
        int colon = host.lastIndexOf(':');
        return colon >= 0 ? host.substring(0, colon) : host;
    }

    private void handlePost(HttpExchange ex) throws IOException {
        byte[] body;
        try (InputStream in = ex.getRequestBody()) {
            body = in.readNBytes(MAX_BODY_BYTES + 1);
        }
        if (body.length > MAX_BODY_BYTES) {
            sendPlain(ex, 413, "Request body too large");
            return;
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(new String(body, StandardCharsets.UTF_8));
        } catch (JsonParseException e) {
            sendJson(ex, 400, rpcError(null, -32700, "Parse error: " + e.getMessage()), null);
            return;
        }

        String sessionHeader = ex.getRequestHeaders().getFirst("Mcp-Session-Id");
        boolean isInitialize = parsed.isJsonObject()
                && "initialize".equals(optString(parsed.getAsJsonObject(), "method"));
        if (sessionHeader != null && !isInitialize && !sessions.contains(sessionHeader)) {
            // Unknown/expired session (e.g. the client restarted): tell the client to re-initialize.
            sendJson(ex, 404, rpcError(null, -32001, "Session not found; re-initialize"), null);
            return;
        }

        String newSession = null;
        if (parsed.isJsonArray()) {
            JsonArray responses = new JsonArray();
            for (JsonElement e : parsed.getAsJsonArray()) {
                JsonObject r = dispatch(e);
                if (r != null) responses.add(r);
            }
            if (responses.isEmpty()) {
                sendPlain(ex, 202, "");
            } else {
                sendJson(ex, 200, responses, null);
            }
            return;
        }
        if (isInitialize) {
            newSession = UUID.randomUUID().toString();
            sessions.add(newSession);
        }
        JsonObject response = dispatch(parsed);
        if (response == null) {
            sendPlain(ex, 202, "");
        } else {
            sendJson(ex, 200, response, newSession);
        }
    }

    // ---------------------------------------------------------------- JSON-RPC

    private JsonObject dispatch(JsonElement message) {
        if (!message.isJsonObject()) {
            return rpcError(null, -32600, "Invalid request");
        }
        JsonObject msg = message.getAsJsonObject();
        JsonElement id = msg.get("id");
        String method = optString(msg, "method");
        if (method == null) {
            // A JSON-RPC response from the client (we never send requests) - acknowledge silently.
            return null;
        }
        boolean notification = id == null || id.isJsonNull();
        JsonObject params = msg.has("params") && msg.get("params").isJsonObject()
                ? msg.getAsJsonObject("params")
                : new JsonObject();
        try {
            JsonObject result = switch (method) {
                case "initialize" -> initialize(params);
                case "ping" -> new JsonObject();
                case "tools/list" -> listTools();
                case "tools/call" -> callTool(params);
                case "notifications/initialized", "notifications/cancelled" -> null;
                default -> {
                    if (method.startsWith("notifications/")) yield null;
                    throw new RpcException(-32601, "Method not found: " + method);
                }
            };
            if (notification) return null;
            JsonObject resp = new JsonObject();
            resp.addProperty("jsonrpc", "2.0");
            resp.add("id", id);
            resp.add("result", result == null ? new JsonObject() : result);
            return resp;
        } catch (RpcException e) {
            return notification ? null : rpcError(id, e.code, e.getMessage());
        } catch (Throwable t) {
            ControllerMcpClient.LOGGER.error("[controller-mcp] Error handling {}", method, t);
            return notification ? null : rpcError(id, -32603, "Internal error: " + t);
        }
    }

    private JsonObject initialize(JsonObject params) {
        String requested = optString(params, "protocolVersion");
        String version = requested != null && SUPPORTED_PROTOCOL_VERSIONS.contains(requested)
                ? requested
                : SUPPORTED_PROTOCOL_VERSIONS.get(0);
        JsonObject result = new JsonObject();
        result.addProperty("protocolVersion", version);
        JsonObject caps = new JsonObject();
        JsonObject toolCaps = new JsonObject();
        toolCaps.addProperty("listChanged", false);
        caps.add("tools", toolCaps);
        result.add("capabilities", caps);
        JsonObject info = new JsonObject();
        info.addProperty("name", "controller-mcp");
        info.addProperty("title", "Minecraft Controller MCP");
        info.addProperty("version", serverVersion);
        result.add("serverInfo", info);
        result.add("_meta", protocolMeta());
        result.addProperty("instructions",
                "Controls a running Minecraft (Fabric) client for automated testing. Query state with "
                        + "connection/world/entity/player, act with chat/input/look/action/gui, and verify with "
                        + "chat_history/screenshot. 'input' replaces the whole movement state on every call.");
        return result;
    }

    private static JsonObject protocolMeta() {
        JsonObject meta = new JsonObject();
        meta.addProperty(PROTOCOL_META_KEY, SLIME_MCP_PROTOCOL);
        return meta;
    }

    private JsonObject listTools() {
        JsonArray arr = new JsonArray();
        for (McpTool tool : tools.values()) {
            JsonObject t = new JsonObject();
            t.addProperty("name", tool.name());
            t.addProperty("description", tool.description());
            t.add("inputSchema", tool.inputSchema());
            JsonObject meta = new JsonObject();
            meta.addProperty("controller-mcp/tier", tool.tier().name().toLowerCase(Locale.ROOT));
            t.add("_meta", meta);
            arr.add(t);
        }
        JsonObject result = new JsonObject();
        result.add("tools", arr);
        result.add("_meta", protocolMeta());
        return result;
    }

    private JsonObject callTool(JsonObject params) {
        String name = optString(params, "name");
        McpTool tool = name == null ? null : tools.get(name);
        if (tool == null) {
            throw new RpcException(-32602, "Unknown tool: " + name);
        }
        JsonObject arguments = params.has("arguments") && params.get("arguments").isJsonObject()
                ? params.getAsJsonObject("arguments")
                : new JsonObject();
        ToolResult result;
        try {
            result = tool.call(new Args(arguments));
        } catch (ToolException e) {
            result = ToolResult.error(e.getMessage());
        } catch (Throwable t) {
            ControllerMcpClient.LOGGER.error("[controller-mcp] Tool {} failed", name, t);
            result = ToolResult.error("Tool '" + name + "' failed: " + t);
        }
        return result.toJson();
    }

    // ---------------------------------------------------------------- helpers

    private static String optString(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static JsonObject rpcError(JsonElement id, int code, String message) {
        JsonObject err = new JsonObject();
        err.addProperty("code", code);
        err.addProperty("message", message);
        JsonObject resp = new JsonObject();
        resp.addProperty("jsonrpc", "2.0");
        resp.add("id", id);
        resp.add("error", err);
        return resp;
    }

    private static void sendJson(HttpExchange ex, int status, JsonElement body, String sessionId) throws IOException {
        byte[] bytes = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        if (sessionId != null) {
            ex.getResponseHeaders().set("Mcp-Session-Id", sessionId);
        }
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void sendPlain(HttpExchange ex, int status, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        if (status == 202 || status == 204 || bytes.length == 0) {
            ex.sendResponseHeaders(status, -1);
            return;
        }
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static final class RpcException extends RuntimeException {
        final int code;

        RpcException(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
