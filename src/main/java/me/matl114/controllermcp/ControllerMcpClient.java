package me.matl114.controllermcp;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import me.matl114.controllermcp.control.ControlState;
import me.matl114.controllermcp.mcp.McpServer;
import me.matl114.controllermcp.tools.AccountTool;
import me.matl114.controllermcp.tools.ActionTool;
import me.matl114.controllermcp.tools.ChatSuggestionTool;
import me.matl114.controllermcp.tools.ClientCommandTool;
import me.matl114.controllermcp.tools.ConfigTool;
import me.matl114.controllermcp.tools.PacketDebugTool;
import me.matl114.controllermcp.tools.PathfindTool;
import me.matl114.controllermcp.tools.ExecuteJsTool;
import me.matl114.controllermcp.tools.JsMacrosTool;
import me.matl114.controllermcp.tools.SlimefunHelperTool;
import me.matl114.controllermcp.tools.ChatHistoryTool;
import me.matl114.controllermcp.tools.ChatTool;
import me.matl114.controllermcp.tools.ConnectionTool;
import me.matl114.controllermcp.tools.EntityTool;
import me.matl114.controllermcp.tools.GuiTool;
import me.matl114.controllermcp.tools.InputTool;
import me.matl114.controllermcp.tools.LocalWorldTool;
import me.matl114.controllermcp.tools.LookTool;
import me.matl114.controllermcp.tools.MineTool;
import me.matl114.controllermcp.tools.PlayerTool;
import me.matl114.controllermcp.tools.ScreenshotTool;
import me.matl114.controllermcp.tools.ViaProtocolTool;
import me.matl114.controllermcp.tools.WorldTool;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ControllerMcpClient implements ClientModInitializer {
    public static final String MOD_ID = "controller-mcp";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static McpConfig config = new McpConfig();
    private static McpServer server;
    /** Multi-tick jobs run at the end of each client tick; a job returns true when finished. */
    private static final List<Predicate<MinecraftClient>> TICK_TASKS = new ArrayList<>();

    public static McpConfig config() {
        return config;
    }

    /** Must be called on the client thread. */
    public static void addTickTask(Predicate<MinecraftClient> task) {
        TICK_TASKS.add(task);
    }

    @Override
    public void onInitializeClient() {
        config = McpConfig.load();
        String version = FabricLoader.getInstance()
                .getModContainer(MOD_ID)
                .map(c -> c.getMetadata().getVersion().getFriendlyString())
                .orElse("dev");

        ClientTickEvents.START_CLIENT_TICK.register(client -> ControlState.get().onStartTick(client));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!TICK_TASKS.isEmpty()) {
                List<Predicate<MinecraftClient>> snapshot = new ArrayList<>(TICK_TASKS);
                for (Predicate<MinecraftClient> t : snapshot) {
                    boolean finished;
                    try {
                        finished = t.test(client);
                    } catch (Throwable e) {
                        LOGGER.error("[controller-mcp] tick task failed", e);
                        finished = true;
                    }
                    if (finished) TICK_TASKS.remove(t);
                }
            }
        });

        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            if (config.disablePauseOnLostFocus) {
                client.options.pauseOnLostFocus = false;
            }
            startServer(version);
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            ControlState.get().releaseAll("client stopping");
            if (server != null) {
                server.stop();
                server = null;
                LOGGER.info("[controller-mcp] MCP server stopped");
            }
        });
    }

    private static void startServer(String version) {
        McpServer s = new McpServer(config, version);
        s.register(new ConnectionTool());
        s.register(new ViaProtocolTool());
        s.register(new WorldTool());
        s.register(new EntityTool());
        s.register(new PlayerTool());
        s.register(new ChatTool());
        s.register(new InputTool());
        s.register(new LookTool());
        s.register(new ActionTool());
        s.register(new MineTool());
        s.register(new GuiTool());
        s.register(new ChatHistoryTool());
        s.register(new PacketDebugTool());
        s.register(new ConfigTool());
        s.register(new PathfindTool());
        s.register(new ClientCommandTool());
        s.register(new ChatSuggestionTool());
        s.register(new ScreenshotTool());
        s.register(new LocalWorldTool());
        s.register(new AccountTool());
        s.register(new ExecuteJsTool());
        s.register(new JsMacrosTool());
        s.register(new SlimefunHelperTool());
        try {
            s.start();
            server = s;
            // Stable line for launchers/agents to wait on.
            LOGGER.info("[controller-mcp] MCP server ready at {}", s.endpoint());
        } catch (Exception e) {
            LOGGER.error("[controller-mcp] MCP server FAILED to start on {}:{}: {}", config.host, config.port, e.getMessage(), e);
        }
    }
}
