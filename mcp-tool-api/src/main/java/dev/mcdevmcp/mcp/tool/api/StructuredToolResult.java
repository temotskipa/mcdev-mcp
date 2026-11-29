package dev.mcdevmcp.mcp.tool.api;

import io.modelcontextprotocol.modern.McpSchema.Content;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public value record StructuredToolResult<T>(List<Content> content, T structuredContent, boolean isError) implements ToolResult<T> {
    public StructuredToolResult {
        content = List.copyOf(Objects.requireNonNull(content, "content"));
        Objects.requireNonNull(structuredContent, "structuredContent");
    }

    @Override
    public Optional<T> structuredValue() {
        return Optional.of(structuredContent);
    }
}
