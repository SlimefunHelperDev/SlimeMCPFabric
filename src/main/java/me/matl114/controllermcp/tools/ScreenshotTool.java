package me.matl114.controllermcp.tools;

import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.ControllerMcpClient;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.util.Util;

public final class ScreenshotTool implements McpTool {
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss.SSS");

    @Override
    public Tier tier() {
        return Tier.GUI;
    }

    @Override
    public String name() {
        return "screenshot";
    }

    @Override
    public String description() {
        return "Capture the current game frame with vanilla ScreenshotRecorder (includes HUD and open GUI). "
                + "The capture completes asynchronously on the render thread; this call returns only after the PNG "
                + "is written. Returns a PNG image content block plus width/height/file path. Frames wider than "
                + "'maxWidth' (default from config) are downscaled by an integer factor. With save=false the file "
                + "is deleted after it is read; otherwise it stays in screenshots/controller-mcp/.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .integer("maxWidth", "Maximum width in pixels before downscaling")
                .bool("save", "Keep the PNG file on disk (default true)")
                .bool("includeImage", "Return the image data inline (default true)")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        int maxWidth = args.integer("maxWidth", ControllerMcpClient.config().screenshotMaxWidth, 16, 16384);
        boolean save = args.bool("save", true);
        boolean includeImage = args.bool("includeImage", true);
        CompletableFuture<JsonObject> done = new CompletableFuture<>();

        ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            Framebuffer fb = client.getFramebuffer();
            int w = fb.textureWidth;
            int h = fb.textureHeight;
            int factor = downscaleFactor(w, h, maxWidth);
            Path dir = client.runDirectory.toPath().resolve("screenshots").resolve("controller-mcp");
            Path file = dir.resolve(LocalDateTime.now().format(NAME) + ".png");
            ScreenshotRecorder.takeScreenshot(fb, factor, image -> Util.getIoWorkerExecutor().execute(() -> {
                try (NativeImage img = image) {
                    Files.createDirectories(dir);
                    img.writeTo(file);
                    JsonObject o = new JsonObject();
                    o.addProperty("width", img.getWidth());
                    o.addProperty("height", img.getHeight());
                    o.addProperty("framebufferWidth", w);
                    o.addProperty("framebufferHeight", h);
                    o.addProperty("downscaleFactor", factor);
                    o.addProperty("format", "png");
                    o.addProperty("file", file.toAbsolutePath().toString());
                    done.complete(o);
                } catch (Throwable t) {
                    done.completeExceptionally(new ToolException("Failed to save screenshot: " + t, t));
                }
            }));
            return null;
        });

        JsonObject meta = ClientThread.await(done, 15_000);
        Path file = Path.of(meta.get("file").getAsString());
        String base64 = null;
        try {
            if (includeImage) base64 = Base64.getEncoder().encodeToString(Files.readAllBytes(file));
            if (!save) {
                Files.deleteIfExists(file);
                meta.addProperty("file", (String) null);
                meta.addProperty("deleted", true);
            }
        } catch (java.io.IOException e) {
            throw new ToolException("Failed to read screenshot file: " + e);
        }
        ToolResult r = ToolResult.json(meta);
        if (base64 != null) r.addImage(base64, "image/png");
        return r;
    }

    /** Smallest integer factor that divides both dimensions and brings the width under maxWidth. */
    private static int downscaleFactor(int w, int h, int maxWidth) {
        if (w <= maxWidth) return 1;
        for (int f = (w + maxWidth - 1) / maxWidth; f <= 16; f++) {
            if (w % f == 0 && h % f == 0) return f;
        }
        return 1;
    }
}
