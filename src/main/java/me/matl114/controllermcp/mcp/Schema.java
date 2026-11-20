package me.matl114.controllermcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** Small builder for tool input JSON Schemas. */
public final class Schema {
    private final JsonObject root = new JsonObject();
    private final JsonObject props = new JsonObject();
    private final JsonArray required = new JsonArray();

    private Schema() {
        root.addProperty("type", "object");
        root.add("properties", props);
    }

    public static Schema object() {
        return new Schema();
    }

    private Schema prop(String name, String type, String description) {
        JsonObject p = new JsonObject();
        p.addProperty("type", type);
        p.addProperty("description", description);
        props.add(name, p);
        return this;
    }

    public Schema str(String name, String description) {
        return prop(name, "string", description);
    }

    public Schema num(String name, String description) {
        return prop(name, "number", description);
    }

    public Schema integer(String name, String description) {
        return prop(name, "integer", description);
    }

    public Schema bool(String name, String description) {
        return prop(name, "boolean", description);
    }

    public Schema enumStr(String name, String description, String... values) {
        JsonObject p = new JsonObject();
        p.addProperty("type", "string");
        p.addProperty("description", description);
        JsonArray arr = new JsonArray();
        for (String v : values) arr.add(v);
        p.add("enum", arr);
        props.add(name, p);
        return this;
    }

    public Schema strArray(String name, String description) {
        JsonObject p = new JsonObject();
        p.addProperty("type", "array");
        p.addProperty("description", description);
        JsonObject items = new JsonObject();
        items.addProperty("type", "string");
        p.add("items", items);
        props.add(name, p);
        return this;
    }

    public Schema required(String... names) {
        for (String n : names) required.add(n);
        return this;
    }

    public JsonObject build() {
        if (!required.isEmpty()) root.add("required", required);
        root.addProperty("additionalProperties", false);
        return root;
    }
}
