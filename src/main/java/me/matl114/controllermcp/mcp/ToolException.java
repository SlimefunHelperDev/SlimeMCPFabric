package me.matl114.controllermcp.mcp;

/** A tool-level failure. Reported to the agent as a tool result with {@code isError: true}. */
public class ToolException extends RuntimeException {
    public ToolException(String message) {
        super(message);
    }

    public ToolException(String message, Throwable cause) {
        super(message, cause);
    }
}
