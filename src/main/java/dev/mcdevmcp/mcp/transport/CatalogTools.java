package dev.mcdevmcp.mcp.transport;

import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.feature.McpAsyncTool;
import io.modelcontextprotocol.modern.server.feature.McpAsyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.SequencedMap;

/**
 * The enabled tools of one server, fixed for its lifetime and listed in catalog order on a single page.
 */
value class CatalogTools implements McpAsyncToolRepository {
    private final ToolsPage page;
    private final Map<String, McpAsyncTool> tools;

    CatalogTools(SequencedMap<String, McpAsyncTool> tools) {
        this.page = ToolsPage.of(tools.sequencedValues().stream().map(McpAsyncTool::definition).toList());
        this.tools = Map.copyOf(tools);
    }

    @Override
    public Mono<ToolsPage> list(McpRequestContext context, String cursor) {
        return cursor == null ? Mono.just(page) : Mono.error(McpException.invalidParams("Unknown cursor: " + cursor));
    }

    @Override
    public Mono<McpAsyncTool> find(McpRequestContext context, String name) {
        return Mono.justOrEmpty(name == null ? null : tools.get(name));
    }
}
