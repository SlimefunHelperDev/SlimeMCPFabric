package me.matl114.controllermcp.integration.ias;

import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import me.matl114.controllermcp.mcp.ToolException;
import net.minecraft.client.MinecraftClient;
import ru.vidtu.ias.IAS;
import ru.vidtu.ias.IASMinecraft;
import ru.vidtu.ias.account.Account;
import ru.vidtu.ias.account.MicrosoftAccount;
import ru.vidtu.ias.account.OfflineAccount;
import ru.vidtu.ias.auth.LoginData;
import ru.vidtu.ias.auth.handlers.LoginHandler;
import ru.vidtu.ias.config.IASStorage;

/**
 * The only class that touches In-Game Account Switcher (IAS) types. It is loaded only when the {@code ias} mod
 * is present, so the mod keeps working without IAS. Tokens never leave this class: results contain only
 * names, UUIDs and account types.
 */
public final class IasBridge {
    private IasBridge() {}

    public static boolean disabled() {
        return IAS.disabled();
    }

    /** Snapshot of the stored accounts. Call on the client thread (IAS screens mutate the list there). */
    public static List<JsonObject> listAccounts() {
        List<JsonObject> out = new ArrayList<>();
        List<Account> accounts = IASStorage.ACCOUNTS;
        for (int i = 0; i < accounts.size(); i++) out.add(describe(i, accounts.get(i)));
        return out;
    }

    private static JsonObject describe(int index, Account a) {
        JsonObject o = new JsonObject();
        o.addProperty("index", index);
        o.addProperty("name", a.name());
        o.addProperty("uuid", String.valueOf(a.uuid()));
        o.addProperty("type", a.type());
        o.addProperty("online", !(a instanceof OfflineAccount));
        o.addProperty("canLogin", a.canLogin());
        o.addProperty("storedInsecurely", a.insecure());
        String crypt = cryptType(a);
        if (crypt != null) {
            o.addProperty("encryption", crypt.contains("password") ? "password"
                    : crypt.contains("hardware") ? "hardware" : crypt.contains("dummy") ? "none" : crypt);
            o.addProperty("requiresPassword", crypt.contains("password"));
        } else {
            o.addProperty("requiresPassword", false);
        }
        return o;
    }

    /**
     * Storage encryption of a Microsoft account: the first UTF string of its stored data
     * ({@code ias:password_crypt_v1}, {@code ias:hardware_crypt_v2}, {@code ias:dummy_crypt_v1}, ...).
     * {@code null} for offline accounts or if it cannot be read.
     */
    private static String cryptType(Account a) {
        if (!(a instanceof MicrosoftAccount)) return null;
        try {
            Field f = MicrosoftAccount.class.getDeclaredField("data");
            f.setAccessible(true);
            byte[] data = (byte[]) f.get(a);
            return new DataInputStream(new ByteArrayInputStream(data)).readUTF();
        } catch (ReflectiveOperationException | IOException | RuntimeException e) {
            return null;
        }
    }

    /** Resolves an account by index, UUID or (case-insensitive, unique) name. Client thread. */
    public static Account find(String query) {
        List<Account> accounts = IASStorage.ACCOUNTS;
        String q = query.trim();
        if (q.matches("\\d+")) {
            int i = Integer.parseInt(q);
            if (i < accounts.size()) return accounts.get(i);
        }
        try {
            UUID uuid = UUID.fromString(q);
            for (Account a : accounts) if (uuid.equals(a.uuid())) return a;
        } catch (IllegalArgumentException ignored) {
            // not a UUID
        }
        List<Account> byName = accounts.stream().filter(a -> a.name().equalsIgnoreCase(q)).toList();
        if (byName.size() > 1) {
            throw new ToolException("Account name '" + q + "' matches " + byName.size() + " accounts; use index or uuid");
        }
        if (byName.isEmpty()) throw new ToolException("No IAS account matches '" + q + "'; see action=list");
        return byName.get(0);
    }

    public static JsonObject describe(Account a) {
        return describe(IASStorage.ACCOUNTS.indexOf(a), a);
    }

    /** Adds an offline account (or returns the existing one with the same name). Client thread. */
    public static JsonObject addOffline(String name) {
        for (Account a : IASStorage.ACCOUNTS) {
            if (a instanceof OfflineAccount && a.name().equals(name)) {
                JsonObject o = describe(a);
                o.addProperty("created", false);
                return o;
            }
        }
        OfflineAccount account = new OfflineAccount(name, OfflineAccount.uuid(name));
        IASStorage.ACCOUNTS.add(account);
        IAS.disclaimersStorage();
        IAS.saveStorage();
        JsonObject o = describe(account);
        o.addProperty("created", true);
        return o;
    }

    /**
     * Logs in with the IAS account (token refresh for Microsoft accounts happens inside IAS) and switches the
     * client session via {@link IASMinecraft#account}. IAS itself refuses to switch while connected.
     */
    public static CompletableFuture<JsonObject> login(Account account, String password) {
        CompletableFuture<JsonObject> result = new CompletableFuture<>();
        AtomicReference<String> lastStage = new AtomicReference<>();
        AtomicBoolean cancelled = new AtomicBoolean();
        MinecraftClient client = MinecraftClient.getInstance();
        if (!account.canLogin()) {
            // Offline accounts have no authentication step; IAS's account list switches to them directly.
            String name = account.name();
            switchTo(client, new LoginData(name, OfflineAccount.uuid(name), "ias:offline", false), false, result);
            return result;
        }
        account.login(new LoginHandler() {
            @Override
            public boolean cancelled() {
                return cancelled.get() || result.isDone();
            }

            @Override
            public void stage(String stage, Object... args) {
                lastStage.set(stage);
            }

            @Override
            public CompletableFuture<String> password() {
                if (password == null || password.isEmpty()) {
                    return CompletableFuture.failedFuture(new IllegalStateException(
                            "This IAS account uses password encryption; pass 'password' (the IAS storage "
                                    + "password set when the account was added)"));
                }
                return CompletableFuture.completedFuture(password);
            }

            @Override
            public void success(LoginData data, boolean changed) {
                switchTo(client, data, changed, result);
            }

            @Override
            public void error(Throwable error) {
                String stage = lastStage.get();
                result.completeExceptionally(new ToolException("IAS login failed"
                        + (stage != null ? " at stage '" + stage + "'" : "") + ": " + rootMessage(error), error));
            }
        });
        result.whenComplete((v, t) -> cancelled.set(true));
        return result;
    }

    private static void switchTo(MinecraftClient client, LoginData data, boolean changed, CompletableFuture<JsonObject> result) {
        client.execute(() -> {
            if (changed) {
                // Refreshed tokens: persist them like IAS's own login popup does.
                IAS.disclaimersStorage();
                IAS.saveStorage();
            }
            IASMinecraft.account(client, data).whenComplete((v, t) -> {
                if (t != null) {
                    result.completeExceptionally(new ToolException("IAS could not switch the session: " + rootMessage(t), t));
                    return;
                }
                JsonObject o = new JsonObject();
                o.addProperty("switched", true);
                o.addProperty("name", data.name());
                o.addProperty("uuid", String.valueOf(data.uuid()));
                o.addProperty("online", data.online());
                o.addProperty("storageUpdated", changed);
                result.complete(o);
            });
        });
    }

    private static String rootMessage(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        String m = c.getMessage();
        return m == null || m.isBlank() ? c.getClass().getSimpleName() : m;
    }
}
