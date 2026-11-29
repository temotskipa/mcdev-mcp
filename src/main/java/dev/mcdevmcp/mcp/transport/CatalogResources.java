package dev.mcdevmcp.mcp.transport;

import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema.Resource;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.feature.McpAsyncResource;
import io.modelcontextprotocol.modern.server.feature.McpAsyncResourceRepository;
import io.modelcontextprotocol.modern.server.feature.ResourcesPage;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The guide resources of one server: a fixed list on a single page, each read by the same catalog-backed handler.
 */
value class CatalogResources implements McpAsyncResourceRepository {
    private final ResourcesPage page;
    private final Set<String> uris;
    private final McpAsyncResource readable;

    CatalogResources(List<Resource> resources, McpAsyncResource readable) {
        this.page = ResourcesPage.of(List.copyOf(resources));
        this.uris = resources.stream().map(Resource::uri).collect(Collectors.toUnmodifiableSet());
        this.readable = readable;
    }

    @Override
    public Mono<ResourcesPage> list(McpRequestContext context, String cursor) {
        return cursor == null ? Mono.just(page) : Mono.error(McpException.invalidParams("Unknown cursor: " + cursor));
    }

    @Override
    public Mono<McpAsyncResource> find(McpRequestContext context, String uri) {
        return uri != null && uris.contains(uri) ? Mono.just(readable) : Mono.empty();
    }
}
