package me.matl114.controllermcp;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import me.matl114.controllermcp.mcp.ToolException;
import net.minecraft.client.MinecraftClient;

/** Moves work from the HTTP threads onto the Minecraft client thread, with a timeout. */
public final class ClientThread {
    private ClientThread() {}

    public static <T> T call(Supplier<T> task) {
        return call(task, ControllerMcpClient.config().clientThreadTimeoutMillis);
    }

    public static <T> T call(Supplier<T> task, long timeoutMillis) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.isOnThread()) {
            return task.get();
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        client.execute(() -> {
            try {
                future.complete(task.get());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return await(future, timeoutMillis);
    }

    public static <T> T await(CompletableFuture<T> future, long timeoutMillis) {
        try {
            return future.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(false);
            throw new ToolException("Timed out after " + timeoutMillis + " ms waiting for the client thread");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ToolException("Interrupted while waiting for the client thread");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new ToolException("Client thread task failed: " + cause, cause);
        }
    }
}
