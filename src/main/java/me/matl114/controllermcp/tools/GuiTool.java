package me.matl114.controllermcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Locale;
import me.matl114.controllermcp.ClientThread;
import me.matl114.controllermcp.mcp.Args;
import me.matl114.controllermcp.mcp.McpTool;
import me.matl114.controllermcp.mcp.Schema;
import me.matl114.controllermcp.mcp.ToolException;
import me.matl114.controllermcp.mcp.ToolResult;
import me.matl114.controllermcp.mixin.HandledScreenAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.ParentElement;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.input.MouseInput;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;

public final class GuiTool implements McpTool {
    private static final int MAX_DEPTH = 8;

    @Override
    public Tier tier() {
        return Tier.GUI;
    }

    @Override
    public String name() {
        return "gui";
    }

    @Override
    public String description() {
        return "Interact with the currently open Screen (GUI). Every action except 'list' fails when no screen is "
                + "open. action=list: screen type/title, scaled size, elements (id, class, bounds, text, active, "
                + "focused) and, for container screens, slots with screen positions and items. Elements are those "
                + "registered as Screen children; custom-drawn content may be missing. Coordinates are GUI-scaled "
                + "pixels. action=click/move/scroll target an element 'elementId' (its center) or x,y; "
                + "action=type sends text to the focused element; action=key sends a GLFW key code (e.g. 256=Esc, "
                + "257=Enter, 259=Backspace); action=slotClick clicks a container slot through the interaction "
                + "manager (reliable for inventories); action=close closes the screen. 'move' only dispatches "
                + "mouseMoved to the screen; the OS cursor is not moved.";
    }

    @Override
    public JsonObject inputSchema() {
        return Schema.object()
                .enumStr("action", "GUI action", "list", "click", "move", "scroll", "type", "key", "slotClick", "close")
                .str("elementId", "Element id from action=list (e.g. '3' or '2.0')")
                .num("x", "GUI-scaled X")
                .num("y", "GUI-scaled Y")
                .integer("button", "Mouse button: 0 left, 1 right, 2 middle (default 0); slotClick: button arg")
                .bool("doubleClick", "click: report as a double click (default false)")
                .num("amount", "scroll: vertical amount (positive = up, default 1)")
                .num("horizontal", "scroll: horizontal amount (default 0)")
                .str("text", "type: text to send")
                .integer("keyCode", "key: GLFW key code")
                .integer("modifiers", "key/click: GLFW modifier bits (1 shift, 2 ctrl, 4 alt)")
                .integer("slotId", "slotClick: slot id (handler index from action=list)")
                .enumStr("slotAction", "slotClick: action type (default PICKUP)",
                        "PICKUP", "QUICK_MOVE", "SWAP", "CLONE", "THROW", "QUICK_CRAFT", "PICKUP_ALL")
                .required("action")
                .build();
    }

    @Override
    public ToolResult call(Args args) {
        String action = args.mode("action", null, "list", "click", "move", "scroll", "type", "key", "slotClick", "close");
        return ToolResult.json(ClientThread.call(() -> {
            MinecraftClient client = MinecraftClient.getInstance();
            Screen screen = client.currentScreen;
            if (action.equals("list")) {
                return describeScreen(client, true);
            }
            if (screen == null) {
                throw new ToolException("No screen is open; GUI actions are rejected");
            }
            JsonObject o = new JsonObject();
            o.addProperty("action", action);
            o.addProperty("screen", screen.getClass().getName());
            int mods = args.integer("modifiers", 0, 0, 0xFF);
            switch (action) {
                case "click" -> {
                    double[] p = point(screen, args);
                    int button = args.integer("button", 0, 0, 7);
                    Click click = new Click(p[0], p[1], new MouseInput(button, mods));
                    screen.mouseMoved(p[0], p[1]);
                    boolean handled = screen.mouseClicked(click, args.bool("doubleClick", false));
                    // The click may have closed or replaced the screen; release on the screen that got the press.
                    boolean released = screen.mouseReleased(click);
                    o.addProperty("x", p[0]);
                    o.addProperty("y", p[1]);
                    o.addProperty("handled", handled);
                    o.addProperty("releaseHandled", released);
                }
                case "move" -> {
                    double[] p = point(screen, args);
                    screen.mouseMoved(p[0], p[1]);
                    o.addProperty("x", p[0]);
                    o.addProperty("y", p[1]);
                }
                case "scroll" -> {
                    double[] p = point(screen, args);
                    boolean handled = screen.mouseScrolled(p[0], p[1], args.dbl("horizontal", 0), args.dbl("amount", 1));
                    o.addProperty("x", p[0]);
                    o.addProperty("y", p[1]);
                    o.addProperty("handled", handled);
                }
                case "type" -> {
                    String text = args.requireString("text");
                    int accepted = 0;
                    for (int cp : text.codePoints().toArray()) {
                        if (screen.charTyped(new CharInput(cp, mods))) accepted++;
                    }
                    o.addProperty("chars", text.codePointCount(0, text.length()));
                    o.addProperty("accepted", accepted);
                    if (screen.getFocused() == null) o.addProperty("note", "No element is focused; click a text field first");
                }
                case "key" -> {
                    int key = args.requireInt("keyCode");
                    KeyInput input = new KeyInput(key, 0, mods);
                    boolean handled = screen.keyPressed(input);
                    screen.keyReleased(input);
                    o.addProperty("handled", handled);
                }
                case "slotClick" -> {
                    if (!(screen instanceof HandledScreen<?> hs)) {
                        throw new ToolException("slotClick requires a container (HandledScreen); open screen is "
                                + screen.getClass().getSimpleName());
                    }
                    if (client.interactionManager == null || client.player == null) {
                        throw new ToolException("No player/interaction manager");
                    }
                    ScreenHandler handler = hs.getScreenHandler();
                    int slotId = args.requireInt("slotId");
                    if (slotId != -999 && (slotId < 0 || slotId >= handler.slots.size())) {
                        throw new ToolException("slotId out of range [0, " + (handler.slots.size() - 1) + "] (or -999 for outside)");
                    }
                    SlotActionType type = SlotActionType.valueOf(
                            args.string("slotAction", "PICKUP").toUpperCase(Locale.ROOT));
                    int button = args.integer("button", 0, 0, 40);
                    client.interactionManager.clickSlot(handler.syncId, slotId, button, type, client.player);
                    o.addProperty("slotId", slotId);
                    o.addProperty("slotAction", type.name());
                    o.add("cursorStack", Json.item(handler.getCursorStack()));
                    if (slotId >= 0) o.add("slotStack", Json.item(handler.slots.get(slotId).getStack()));
                }
                case "close" -> screen.close();
                default -> throw new ToolException("unreachable");
            }
            Screen after = client.currentScreen;
            o.addProperty("screenAfter", after == null ? null : after.getClass().getName());
            o.addProperty("screenChanged", after != screen);
            return o;
        }));
    }

    private static double[] point(Screen screen, Args args) {
        if (args.has("elementId")) {
            Element e = findElement(screen, args.requireString("elementId"));
            ScreenRect r = e.getNavigationFocus();
            return new double[] {r.getLeft() + r.width() / 2.0, r.getTop() + r.height() / 2.0};
        }
        if (!args.has("x") || !args.has("y")) throw new ToolException("Provide 'elementId' or both 'x' and 'y'");
        return new double[] {args.requireDbl("x"), args.requireDbl("y")};
    }

    private static Element findElement(Screen screen, String id) {
        ParentElement parent = screen;
        Element current = null;
        for (String part : id.split("\\.")) {
            if (parent == null) throw new ToolException("Element '" + id + "' not found (not a container at '" + part + "')");
            int idx;
            try {
                idx = Integer.parseInt(part);
            } catch (NumberFormatException e) {
                throw new ToolException("Malformed elementId '" + id + "'");
            }
            List<? extends Element> children = parent.children();
            if (idx < 0 || idx >= children.size()) throw new ToolException("Element '" + id + "' not found");
            current = children.get(idx);
            parent = current instanceof ParentElement pe ? pe : null;
        }
        if (current == null) throw new ToolException("Element '" + id + "' not found");
        return current;
    }

    // ---------------------------------------------------------------- description

    public static JsonObject describeScreen(MinecraftClient client, boolean withElements) {
        Screen screen = client.currentScreen;
        JsonObject o = new JsonObject();
        o.addProperty("open", screen != null);
        if (screen == null) return o;
        o.addProperty("class", screen.getClass().getName());
        o.addProperty("title", screen.getTitle().getString());
        o.addProperty("width", screen.width);
        o.addProperty("height", screen.height);
        o.addProperty("pausesGame", screen.shouldPause());
        o.addProperty("guiScale", client.getWindow().getScaleFactor());
        if (screen instanceof HandledScreen<?> hs) {
            o.add("container", container(hs));
        }
        if (withElements) {
            JsonArray arr = new JsonArray();
            walk(screen, "", 0, screen.getFocused(), arr);
            o.add("elements", arr);
            o.addProperty("elementCount", arr.size());
        }
        return o;
    }

    private static void walk(ParentElement parent, String prefix, int depth, Element focused, JsonArray out) {
        List<? extends Element> children = parent.children();
        for (int i = 0; i < children.size(); i++) {
            Element e = children.get(i);
            String id = prefix.isEmpty() ? String.valueOf(i) : prefix + "." + i;
            out.add(element(e, id, focused));
            if (e instanceof ParentElement pe && depth < MAX_DEPTH) {
                walk(pe, id, depth + 1, pe.getFocused(), out);
            }
        }
    }

    private static JsonObject element(Element e, String id, Element focused) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("class", e.getClass().getName());
        try {
            ScreenRect r = e.getNavigationFocus();
            o.addProperty("x", r.getLeft());
            o.addProperty("y", r.getTop());
            o.addProperty("width", r.width());
            o.addProperty("height", r.height());
        } catch (Throwable ignored) {
            // some elements cannot report bounds
        }
        o.addProperty("focused", e == focused || e.isFocused());
        JsonArray actions = new JsonArray();
        actions.add("click");
        actions.add("scroll");
        if (e instanceof ClickableWidget w) {
            o.addProperty("text", w.getMessage().getString());
            o.addProperty("active", w.active);
            o.addProperty("visible", w.visible);
        }
        if (e instanceof TextFieldWidget tf) {
            o.addProperty("value", tf.getText());
            actions.add("type");
        }
        if (e instanceof ParentElement pe) {
            o.addProperty("childCount", pe.children().size());
        }
        o.add("actions", actions);
        return o;
    }

    private static JsonObject container(HandledScreen<?> hs) {
        HandledScreenAccessor acc = (HandledScreenAccessor) hs;
        ScreenHandler handler = hs.getScreenHandler();
        JsonObject o = new JsonObject();
        o.addProperty("handlerClass", handler.getClass().getName());
        o.addProperty("syncId", handler.syncId);
        o.addProperty("left", acc.controllermcp$getX());
        o.addProperty("top", acc.controllermcp$getY());
        o.addProperty("backgroundWidth", acc.controllermcp$getBackgroundWidth());
        o.addProperty("backgroundHeight", acc.controllermcp$getBackgroundHeight());
        o.add("cursorStack", Json.item(handler.getCursorStack()));
        JsonArray slots = new JsonArray();
        for (Slot s : handler.slots) {
            JsonObject j = new JsonObject();
            j.addProperty("slotId", s.id);
            j.addProperty("inventory", s.inventory.getClass().getSimpleName());
            j.addProperty("index", s.getIndex());
            // Slot x/y are relative to the container; +8 gives the center of the 16x16 slot in screen coords.
            j.addProperty("centerX", acc.controllermcp$getX() + s.x + 8);
            j.addProperty("centerY", acc.controllermcp$getY() + s.y + 8);
            j.add("item", Json.item(s.getStack()));
            slots.add(j);
        }
        o.add("slots", slots);
        return o;
    }
}
