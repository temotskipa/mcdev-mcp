package dev.mcdevmcp.mcp.tool.api;

import io.modelcontextprotocol.spec.McpSchema.Content;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

// The result slot is phantom for content-only results, preserving the output
// type at output-binding handler boundaries without exposing it on the wire.
public sealed interface ToolResult<O> permits ContentToolResult, StructuredToolResult {
    static <O> ContentToolResult<O> content(List<? extends Content> content, boolean isError) {
        Objects.requireNonNull(content, "content");
        return new ContentToolResult<>(content.stream().map(value -> Objects.requireNonNull(value, "content element")).map(Content.class::cast).toList(), isError);
    }

    static <O> ContentToolResult<O> text(String text) {
        return content(List.of(TextContent.builder(text).build()), false);
    }

    static <O> ContentToolResult<O> error(String text) {
        return content(List.of(TextContent.builder(text).build()), true);
    }

    static <O> StructuredToolResult<O> structured(O value, String fallbackText) {
        return new StructuredToolResult<>(List.of(TextContent.builder(fallbackText).build()), value, false);
    }

    List<Content> content();

    boolean isError();

    default Optional<O> structuredValue() {
        return Optional.empty();
    }
}