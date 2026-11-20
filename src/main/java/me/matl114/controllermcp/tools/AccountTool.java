package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.integration.ias.IasBridge;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.session.Session;

public final class AccountTool implements McpTool {
    @Override
    public Tier tier() {
        return Tier.GUI;
    }

    @Override
    public String name() {
        return "account";
    }

    @Override
    public String description() {
        return "Game account (session) switching through In-Game Account Switcher (IAS, Fabric only). "
                + "action=current: the active session's name and UUID (works without IAS). action=list: accounts "
                + "stored in IAS (index, name, uuid, type, online). action=login: log in with the IAS account "
                + "'account' (index, uuid or name) and switch the client session without restarting; Microsoft "
                + "accounts refresh their tokens inside IAS (password-encrypted storage needs 'password'). Only "
                + "allowed while not connected to a world or server (leave first). action=addOffline: store an "
                + "offline account 'name'. Access tokens are never returned. Adding Microsoft accounts requires "
                + "the IAS screen (browser/device-code sign-in by the user).";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("action", "Operation", "current", "list", "login", "addOffline")
                .str("account", "login: IAS account index, uuid or name")
                .str("name", "addOffline: player name")
                .str("password", "login: IAS storage password, only for password-encrypted accounts")
                .integer("waitMillis", "login: max wait for authentication and the switch (default 60000)")
                .required("action")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String action = args.mode("action", null, "current", "list", "login", "addOffline");
        if (action.equals("current")) {
            return ToolResult.json(ClientThread.call(AccountTool::current));
        }
        if (!FabricLoader.getInstance().isModLoaded("ias")) {
            JsonObject o = new JsonObject();
            o.addProperty("available", false);
            o.addProperty("reason", "In-Game Account Switcher (mod id 'ias') is not installed");
            return ToolResult.json(o);
        }
        try {
            return switch (action) {
                case "list" -> ToolResult.json(ClientThread.call(() -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("available", true);
                    o.addProperty("iasDisabled", IasBridge.disabled());
                    JsonArray arr = new JsonArray();
                    IasBridge.listAccounts().forEach(arr::add);
                    o.addProperty("count", arr.size());
                    o.add("accounts", arr);
                    o.add("current", current());
                    return o;
                }));
                case "addOffline" -> {
                    String name = args.requireString("name").trim();
                    if (name.isEmpty() || name.length() > 16) throw new ToolException("'name' must be 1-16 characters");
                    yield ToolResult.json(ClientThread.call(() -> IasBridge.addOffline(name)));
                }
                default -> login(args);
            };
        } catch (LinkageError e) {
            throw new ToolException("Installed IAS version is not compatible with this integration: " + e);
        }
    }

    private static ToolResult login(Args args) {
        String query = args.requireString("account");
        String password = args.string("password", null);
        int waitMillis = args.integer("waitMillis", 60_000, 1_000, 600_000);
        JsonObject before = ClientThread.call(AccountTool::current);
        CompletableFuture<JsonObject> future = ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.world != null || client.getNetworkHandler() != null) {
                throw new ToolException("Account switching is only allowed while disconnected; use local_world "
                        + "action=leave first");
            }
            if (IasBridge.disabled()) throw new ToolException("IAS is disabled in its config");
            return IasBridge.login(IasBridge.find(query), password);
        });
        JsonObject o = ClientThread.await(future, waitMillis);
        o.add("previous", before);
        o.add("current", ClientThread.call(AccountTool::current));
        return ToolResult.json(o);
    }

    private static JsonObject current() {
        Session s = MinecraftClient.getInstance().getSession();
        JsonObject o = new JsonObject();
        o.addProperty("name", s.getUsername());
        o.addProperty("uuid", String.valueOf(s.getUuidOrNull()));
        return o;
    }
}
