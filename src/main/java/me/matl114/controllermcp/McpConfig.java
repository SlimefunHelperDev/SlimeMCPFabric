package me.matl114.controllermcp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Mod configuration, stored as JSON at {@code config/controller-mcp.json}.
 *
 * <p>The port can be overridden with the system property {@code controllermcp.port} or the
 * environment variable {@code CONTROLLER_MCP_PORT}, so a launcher can pick a free port per instance.
 */
public final class McpConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Bind address. Only loopback addresses are accepted unless {@link #allowNonLoopbackBind} is set. */
    public String host = "127.0.0.1";

    public int port = 25580;

    /** HTTP path of the Streamable HTTP endpoint. */
    public String path = "/mcp";

    /** Optional bearer token. Empty means no token is required (loopback + Host/Origin checks still apply). */
    public String authToken = "";

    /** Extra allowed values for the HTTP Origin header (loopback origins are always allowed). */
    public List<String> allowedOrigins = new ArrayList<>();

    public boolean allowNonLoopbackBind = false;

    /** Timeout for work scheduled on the client thread. */
    public long clientThreadTimeoutMillis = 10_000;

    /** Upper bound for any held input/action. Requests without a duration are held at most this long. */
    public long maxHoldMillis = 10 * 60 * 1000L;

    /** Release held movement input when a Screen (GUI) opens. */
    public boolean releaseInputOnScreenOpen = true;

    /** Disable vanilla "pause on lost focus" so an unfocused test client keeps running. */
    public boolean disablePauseOnLostFocus = true;

    /**
     * Whether closing a Screen (setScreen(null): the gui tool, the server closing a container, Esc, ...) grabs the
     * mouse to the window centre. Vanilla trusts its own focus flag, which starts as true and so also grabs when
     * the window never had focus. {@code "focused"}: grab only when the window is focused (on Windows: the system
     * foreground window, see WindowFocus), not minimized and the cursor inside it; {@code "always"}: vanilla;
     * {@code "never"}: never grab on close.
     * Clicking into the game window still grabs the mouse in every mode.
     */
    public String lockCursorOnScreenClose = CURSOR_LOCK_FOCUSED;

    public static final String CURSOR_LOCK_ALWAYS = "always";
    public static final String CURSOR_LOCK_FOCUSED = "focused";
    public static final String CURSOR_LOCK_NEVER = "never";

    /** Number of received chat messages kept by the chat log. */
    public int chatLogCapacity = 2000;

    /** Maximum blocks examined by a single world scan. */
    public long maxScanVolume = 16_000_000L;

    /** Blocks examined per client tick while scanning (keeps the game responsive). */
    public int scanBlocksPerTick = 400_000;

    /** Maximum number of matches kept for a single scan; exceeding it is reported, never silent. */
    public int maxScanMatches = 200_000;

    /** Maximum screenshot width; larger frames are downscaled by an integer factor. */
    public int screenshotMaxWidth = 1920;

    /**
     * Enables the {@code execute_js} tool (arbitrary JavaScript with direct access to JVM/Minecraft objects).
     * High privilege: anyone who can reach the MCP endpoint can run code in the game process. Off by default.
     */
    public boolean enableExecuteJs = false;

    /** Upper bound for a single execute_js run. */
    public long executeJsMaxTimeoutMillis = 120_000;

    /**
     * Enables the {@code jsmacros} tool's inline code execution ({@code action=run} with {@code code}). Running
     * existing macro files is always allowed when JsMacros is installed. Off by default for the same reason as
     * {@link #enableExecuteJs}.
     */
    public boolean enableJsMacrosInlineCode = false;

    public static McpConfig load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("controller-mcp.json");
        McpConfig config = new McpConfig();
        try {
            if (Files.exists(file)) {
                McpConfig read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), McpConfig.class);
                if (read != null) {
                    config = read;
                }
            }
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(config), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            ControllerMcpClient.LOGGER.error("[controller-mcp] Failed to read/write config {}, using defaults", file, e);
        }
        String override = System.getProperty("controllermcp.port");
        if (override == null || override.isBlank()) {
            override = System.getenv("CONTROLLER_MCP_PORT");
        }
        if (override != null && !override.isBlank()) {
            try {
                config.port = Integer.parseInt(override.trim());
            } catch (NumberFormatException e) {
                ControllerMcpClient.LOGGER.error("[controller-mcp] Ignoring invalid port override '{}'", override);
            }
        }
        if (config.allowedOrigins == null) {
            config.allowedOrigins = new ArrayList<>();
        }
        if (config.lockCursorOnScreenClose == null || !List.of(CURSOR_LOCK_ALWAYS, CURSOR_LOCK_FOCUSED, CURSOR_LOCK_NEVER).contains(config.lockCursorOnScreenClose)) {
            ControllerMcpClient.LOGGER.error("[controller-mcp] Invalid lockCursorOnScreenClose '{}' (always|focused|never), using '{}'",
                    config.lockCursorOnScreenClose, CURSOR_LOCK_FOCUSED);
            config.lockCursorOnScreenClose = CURSOR_LOCK_FOCUSED;
        }
        if (config.path == null || !config.path.startsWith("/")) {
            config.path = "/mcp";
        }
        return config;
    }
}
