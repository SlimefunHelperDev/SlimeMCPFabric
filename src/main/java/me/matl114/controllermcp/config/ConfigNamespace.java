package me.matl114.controllermcp.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;

/** One namespace of the slime-mcp config protocol (GET_CONFIG / MODIFY_CONFIG / RESET_CONFIG). */
public interface ConfigNamespace {
    String name();

    /** Whole namespace as nested JSON (secrets are redacted by the caller). */
    JsonObject content();

    /**
     * Validates all modifications (dot-separated path -> JSON value) against a copy and returns the commit step.
     * Throws IllegalArgumentException without changing anything when any entry is invalid.
     */
    Runnable prepareModify(Map<String, JsonElement> modifications);

    /** Like prepareModify, resetting each path (empty string = the whole namespace) to its default value. */
    Runnable prepareReset(List<String> paths);
}
