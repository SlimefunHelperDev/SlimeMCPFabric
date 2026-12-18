package me.matl114.controllermcp.control;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import me.matl114.controllermcp.ControllerMcpClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;

/**
 * Whether the game window really has the user's attention: focused, not minimized, cursor inside it.
 *
 * <p>On Windows GLFW_FOCUSED compares with GetActiveWindow(), the active window of the game's own thread, which
 * stays the game window while another application is in the foreground (e.g. a client started from a terminal or
 * IDE that never came to the front). There the system foreground window (GetForegroundWindow, through the JNA
 * that Minecraft ships) is compared instead; other platforms use GLFW_FOCUSED. Client thread.
 */
public final class WindowFocus {
    private WindowFocus() {}

    private static boolean foregroundCheckFailed;

    public static boolean isAttended(MinecraftClient client) {
        long handle = client.getWindow().getHandle();
        return isFocused(handle)
                && GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_ICONIFIED) == GLFW.GLFW_FALSE
                && GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_HOVERED) == GLFW.GLFW_TRUE;
    }

    private static boolean isFocused(long handle) {
        if (GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_FOCUSED) != GLFW.GLFW_TRUE) return false;
        if (Util.getOperatingSystem() != Util.OperatingSystem.WINDOWS || foregroundCheckFailed) return true;
        try {
            long hwnd = GLFWNativeWin32.glfwGetWin32Window(handle);
            WinDef.HWND foreground = User32.INSTANCE.GetForegroundWindow();
            return foreground != null && Pointer.nativeValue(foreground.getPointer()) == hwnd;
        } catch (Throwable t) {
            foregroundCheckFailed = true;
            ControllerMcpClient.LOGGER.warn("[controller-mcp] Foreground window check unavailable, using GLFW focus only", t);
            return true;
        }
    }
}
