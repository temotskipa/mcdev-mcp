package dev.mcdevmcp.mcp.tool.api;

import io.modelcontextprotocol.modern.McpSchema.Content;
import io.modelcontextprotocol.modern.McpSchema.ImageContent;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ContentToolResultTest {
    @Test
    void textAndErrorFactoriesProduceSdkTextContentAndFlags() {
        ToolResult<Void> text = ToolResult.text("hello");
        ToolResult<Void> error = ToolResult.error("failed");

        assertEquals("hello", assertInstanceOf(TextContent.class, text.content().getFirst()).text());
        assertEquals("failed", assertInstanceOf(TextContent.class, error.content().getFirst()).text());
        assertFalse(text.isError());
        assertTrue(error.isError());
    }

    @Test
    void acceptsAConcreteSdkContentSubtypeListAndPreservesElementIdentity() {
        ImageContent image = ImageContent.builder("aW1hZ2U=", "image/png").build();
        List<ImageContent> images = List.of(image);

        ToolResult<Void> result = ToolResult.content(images, false);

        assertSame(image, result.content().getFirst());
        assertEquals(List.of(image), result.content());
    }

    @Test
    void defensivelyCopiesContentAndRejectsNullListsOrElements() {
        TextContent text = TextContent.builder("hello").build();
        List<Content> source = new ArrayList<>(List.of(text));
        ContentToolResult<Void> result = new ContentToolResult<>(source, false);
        source.clear();

        assertEquals(List.of(text), result.content());
        assertSame(text, result.content().getFirst());
        assertThrows(UnsupportedOperationException.class, () -> result.content().clear());
        assertThrows(NullPointerException.class, () -> ToolResult.content(null, false));
        assertThrows(NullPointerException.class, () -> new ContentToolResult<Void>(null, false));
        assertThrows(NullPointerException.class, () -> ToolResult.content(Arrays.asList(text, null), false));
        assertThrows(NullPointerException.class, () -> new ContentToolResult<Void>(Arrays.asList(text, null), false));
    }
}