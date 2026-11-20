package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.world.level.storage.LevelStorage;
import net.minecraft.world.level.storage.LevelSummary;

public final class LocalWorldTool implements McpTool {
    @Override
    public String name() {
        return "local_world";
    }

    @Override
    public String description() {
        return "Local (singleplayer) saves. action=list: saves in the client's saves folder with folder name, "
                + "display name, game mode, cheats, version, last played and whether it loads without prompts. "
                + "action=join: open the save given by 'name' (folder name, or display name if unique) on the "
                + "integrated server; waits up to 'waitMillis' (default 60000) until the player is in the world. "
                + "If vanilla shows a prompt (backup/upgrade/experimental/recovery) the call returns with "
                + "inWorld=false and the screen, which can be answered with the gui tool. Requires that no world "
                + "is loaded (use action=leave first). action=leave: disconnect from the current world or server "
                + "(singleplayer saves and returns to the title screen).";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("action", "Operation", "list", "join", "leave")
                .str("name", "join: save folder name (or unique display name)")
                .integer("waitMillis", "join/leave: max wait for the transition (default 60000 / 30000)")
                .required("action")
                .build();
    }

    @Override
    public Tier tier() {
        return Tier.GUI;
    }

    @Override
    public ToolResult call(Args args) {
        String action = args.mode("action", null, "list", "join", "leave");
        return switch (action) {
            case "list" -> ToolResult.json(list());
            case "join" -> join(args.requireString("name"), args.integer("waitMillis", 60_000, 0, 600_000));
            default -> leave(args.integer("waitMillis", 30_000, 0, 600_000));
        };
    }

    private static List<LevelSummary> summaries() {
        CompletableFuture<List<LevelSummary>> f = ClientThread.call(() -> {
            LevelStorage storage = MinecraftClient.getInstance().getLevelStorage();
            try {
                return storage.loadSummaries(storage.getLevelList());
            } catch (Exception e) {
                throw new ToolException("Could not read the saves folder: " + e.getMessage());
            }
        });
        return ClientThread.await(f, 30_000);
    }

    private static JsonObject list() {
        List<LevelSummary> levels = summaries();
        JsonObject o = new JsonObject();
        JsonArray arr = new JsonArray();
        for (LevelSummary s : levels) {
            JsonObject j = new JsonObject();
            j.addProperty("name", s.getName());
            j.addProperty("displayName", s.getDisplayName());
            j.addProperty("gameMode", s.getGameMode().asString());
            j.addProperty("hardcore", s.isHardcore());
            j.addProperty("cheats", s.hasCheats());
            j.addProperty("version", s.getVersion().getString());
            j.addProperty("lastPlayed", s.getLastPlayed());
            j.addProperty("locked", s.isLocked());
            j.addProperty("loadableWithoutPrompt", s.isImmediatelyLoadable());
            j.addProperty("experimental", s.isExperimental());
            arr.add(j);
        }
        o.addProperty("count", arr.size());
        o.add("worlds", arr);
        return o;
    }

    private static ToolResult join(String name, int waitMillis) {
        // Check first: the save that is currently open is locked and may be missing from the list.
        ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (busy(client)) {
                throw new ToolException("A world is already loaded or loading; call local_world action=leave first");
            }
            return null;
        });
        List<LevelSummary> levels = summaries();
        LevelSummary match = null;
        for (LevelSummary s : levels) {
            if (s.getName().equals(name)) match = s;
        }
        if (match == null) {
            List<LevelSummary> byDisplay = levels.stream().filter(s -> s.getDisplayName().equals(name)).toList();
            if (byDisplay.size() > 1) {
                throw new ToolException("Display name '" + name + "' is ambiguous; use the folder name from action=list");
            }
            if (byDisplay.size() == 1) match = byDisplay.get(0);
        }
        if (match == null) throw new ToolException("No local world named '" + name + "'; see action=list");
        if (match.isLocked()) throw new ToolException("World '" + match.getName() + "' is locked (open in another instance?)");
        String folder = match.getName();
        long deadline = System.currentTimeMillis() + waitMillis;
        // Wait for the startup resource reload overlay; it would otherwise replace the loading screen.
        while (ClientThread.call(() -> MinecraftClient.getInstance().getOverlay() != null)) {
            if (System.currentTimeMillis() >= deadline) throw new ToolException("Client is still loading resources");
            sleep(250);
        }
        AtomicBoolean cancelled = new AtomicBoolean();
        ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (busy(client)) {
                throw new ToolException("A world is already loaded or loading; call local_world action=leave first");
            }
            client.createIntegratedServerLoader().start(folder, () -> {
                cancelled.set(true);
                client.setScreen(new TitleScreen());
            });
            return null;
        });
        JsonObject o = waitFor(true, (int) Math.max(0, deadline - System.currentTimeMillis()), cancelled);
        o.addProperty("name", folder);
        return ToolResult.json(o);
    }

    private static boolean busy(MinecraftClient client) {
        return client.world != null || client.getNetworkHandler() != null || client.getServer() != null;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ToolException("Interrupted");
        }
    }

    private static ToolResult leave(int waitMillis) {
        boolean[] wasSingleplayer = new boolean[1];
        ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.world == null) throw new ToolException("No world is loaded");
            wasSingleplayer[0] = client.isInSingleplayer();
            client.disconnect(ClientWorld.QUITTING_MULTIPLAYER_TEXT);
            return null;
        });
        JsonObject o = waitFor(false, waitMillis, new AtomicBoolean());
        o.addProperty("wasSingleplayer", wasSingleplayer[0]);
        return ToolResult.json(o);
    }

    /** Polls until the client is (or is no longer) in a world, a blocking prompt appears, or time runs out. */
    private static JsonObject waitFor(boolean wantInWorld, int waitMillis, AtomicBoolean cancelled) {
        long deadline = System.currentTimeMillis() + waitMillis;
        JsonObject state;
        while (true) {
            state = ClientThread.call(() -> {
                MinecraftClient client = MinecraftClient.getInstance();
                JsonObject s = new JsonObject();
                s.addProperty("inWorld", client.world != null && client.player != null && client.currentScreen == null);
                s.addProperty("worldLoaded", client.world != null);
                s.addProperty("screen", client.currentScreen == null ? null : client.currentScreen.getClass().getName());
                return s;
            });
            boolean inWorld = state.get("inWorld").getAsBoolean();
            boolean loaded = state.get("worldLoaded").getAsBoolean();
            if (wantInWorld ? inWorld : !loaded) break;
            if (cancelled.get()) {
                state.addProperty("cancelled", true);
                state.addProperty("note", "Loading was cancelled (prompt declined or world could not be opened)");
                break;
            }
            String screen = state.get("screen").isJsonNull() ? "" : state.get("screen").getAsString();
            if (wantInWorld && isPrompt(screen)) {
                state.addProperty("note", "A prompt needs an answer; use gui action=list / click");
                break;
            }
            if (System.currentTimeMillis() >= deadline) {
                state.addProperty("timedOut", true);
                break;
            }
            sleep(250);
        }
        return state;
    }

    private static boolean isPrompt(String screenClass) {
        return screenClass.endsWith("BackupPromptScreen")
                || screenClass.endsWith("ConfirmScreen")
                || screenClass.endsWith("NoticeScreen")
                || screenClass.endsWith("RecoverWorldScreen");
    }
}
