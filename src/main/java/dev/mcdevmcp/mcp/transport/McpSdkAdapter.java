package dev.mcdevmcp.mcp.transport;

import dev.mcdevmcp.mcp.ServerDefinition;
import dev.mcdevmcp.mcp.resource.ResourceCatalog;
import dev.mcdevmcp.mcp.resource.ResourceRead;
import dev.mcdevmcp.mcp.tool.ToolCatalog;
import dev.mcdevmcp.mcp.tool.ToolDefinition;
import dev.mcdevmcp.mcp.tool.api.ToolBinding;
import dev.mcdevmcp.mcp.tool.api.ToolResult;
import dev.mcdevmcp.support.ScopeOutcomes;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.McpSchema.*;
import io.modelcontextprotocol.modern.server.McpAsyncResponse;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.feature.McpAsyncResource;
import io.modelcontextprotocol.modern.server.feature.McpAsyncTool;
import io.modelcontextprotocol.modern.server.feature.ResourcesFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.transport.StdioMcpTransport;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.StructuredTaskScope.Joiner;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The only production boundary that exposes Reactor types. It serves MCP 2026-07-28 through the SDK's
 * stateless server: every request carries its protocol version in {@code _meta}, and a client that opens
 * with the older {@code initialize} handshake is refused with the versions the server supports.
 */
public value class McpSdkAdapter {
    private final McpJsonMapper mapper;
    private final ExecutorService blockingExecutor;

    McpSdkAdapter(McpJsonMapper mapper, ExecutorService blockingExecutor) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.blockingExecutor = Objects.requireNonNull(blockingExecutor, "blockingExecutor");
    }

    public static StdioServer startStdio(McpJsonMapper mapper, InputStream input, OutputStream output, ServerDefinition definition, ExecutorService blockingExecutor, AutoCloseable ownedRuntime) {
        Objects.requireNonNull(mapper, "mapper");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(blockingExecutor, "blockingExecutor");
        Objects.requireNonNull(ownedRuntime, "ownedRuntime");

        McpServer server = new McpSdkAdapter(mapper, blockingExecutor).server(definition);
        return StdioServer.start(server, new StdioMcpTransport(server, mapper, input, output), blockingExecutor, ownedRuntime);
    }

    /**
     * Serves the same server over HTTP on the loopback interface. The caller keeps the executor and the runtime
     * if the port cannot be bound; once this returns, closing the server closes them.
     */
    public static LocalHttpServer startHttp(McpJsonMapper mapper, int port, AccessToken token, ServerDefinition definition, ExecutorService blockingExecutor, AutoCloseable ownedRuntime) throws IOException {
        Objects.requireNonNull(mapper, "mapper");
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(blockingExecutor, "blockingExecutor");
        Objects.requireNonNull(ownedRuntime, "ownedRuntime");
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("Port must be between 0 and 65535: " + port);
        }

        McpServer server = new McpSdkAdapter(mapper, blockingExecutor).server(definition);
        return LocalHttpServer.start(server, mapper, port, token, blockingExecutor, ownedRuntime);
    }

    McpServer server(ServerDefinition definition) {
        return McpServer.builder().serverInfo(Implementation.builder(definition.name(), definition.version()).build()).instructions(definition.instructions()).jsonMapper(mapper).feature(ToolsFeature.ofAsync(tools(definition.tools()), mapper, McpJsonDefaults.getSchemaValidator(), 0L, CacheScope.PRIVATE)).feature(ResourcesFeature.ofAsync(resources(definition.resources()), mapper, 0L, CacheScope.PRIVATE)).build();
    }

    CatalogTools tools(ToolCatalog catalog) {
        var tools = new LinkedHashMap<String, McpAsyncTool>();
        for (ToolDefinition definition : catalog.enabledDefinitions()) {
            ToolBinding<?> binding = Objects.requireNonNull(catalog.binding(definition.name()), "Tool binding: " + definition.name());
            tools.put(definition.name(), McpAsyncTool.of(toSdkTool(definition, binding), (_, request) -> invoke(definition, binding, request).map(McpAsyncResponse::<CallToolOutcome>result)));
        }
        return new CatalogTools(tools);
    }

    CatalogResources resources(ResourceCatalog catalog) {
        List<Resource> listed = catalog.definitions().stream().map(definition -> Resource.builder(definition.uri().toString(), definition.name()).title(definition.title()).description(definition.description()).mimeType(definition.mimeType()).build()).toList();
        McpAsyncResource readable = McpAsyncResource.of((_, request) -> readResource(catalog, URI.create(request.uri())).map(McpAsyncResponse::<ReadResourceOutcome>result));
        return new CatalogResources(listed, readable);
    }

    Mono<CallToolResult> call(ToolDefinition definition, CallToolRequest request) {
        ToolBinding<?> binding = Objects.requireNonNull(definition.binding(), "Tool definition has no direct handler: " + definition.name());
        return invoke(definition, binding, request);
    }

    Mono<ReadResourceResult> readResource(ResourceCatalog catalog, URI uri) {
        return Mono.defer(() -> {
            var result = new CompletableFuture<ReadResourceResult>();
            Future<?> task;
            try {
                task = blockingExecutor.submit(() -> {
                    try (var scope = StructuredTaskScope.open(Joiner.<ReadResourceResult>anySuccessfulOrThrow(), config -> config.withName("mcp-resource-read"))) {
                        scope.fork(() -> {
                            ResourceRead read = catalog.read(uri);
                            var contents = TextResourceContents.builder(read.uri().toString(), read.text()).mimeType(read.mimeType()).build();
                            return ReadResourceResult.builder(List.of(contents)).build();
                        });
                        result.complete(scope.join());
                    } catch (ExecutionException exception) {
                        Throwable cause = ScopeOutcomes.cause(exception);
                        result.completeExceptionally(cause);
                        if (cause instanceof Error error) {
                            throw error;
                        }
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        result.cancel(false);
                    } catch (Throwable exception) {
                        result.completeExceptionally(exception);
                        if (exception instanceof Error error) {
                            throw error;
                        }
                    }
                });
            } catch (RuntimeException exception) {
                return Mono.error(exception);
            }
            result.whenComplete((_, _) -> {
                if (result.isCancelled()) {
                    task.cancel(true);
                }
            });
            return Mono.fromFuture(result);
        });
    }

    private Mono<CallToolResult> invoke(ToolDefinition definition, ToolBinding<?> binding, CallToolRequest request) {
        return Mono.defer(() -> {
            var cancelled = new AtomicBoolean();
            CompletionStage<? extends ToolResult<?>> stage;
            try {
                Map<String, Object> arguments = request.arguments();
                stage = Objects.requireNonNull(binding.invoke(mapper, arguments == null ? Map.of() : arguments, cancelled::get), "Tool handler returned null: " + definition.name());
            } catch (RuntimeException exception) {
                return Mono.just(error(definition.name(), exception));
            }

            CompletableFuture<? extends ToolResult<?>> future;
            try {
                future = stage.toCompletableFuture();
            } catch (RuntimeException exception) {
                return Mono.just(error(definition.name(), exception));
            }

            return Mono.fromFuture(future).map(result -> toSdkResult(definition, binding, result)).onErrorResume(exception -> Mono.just(error(definition.name(), exception))).doOnCancel(() -> {
                cancelled.set(true);
                future.cancel(true);
            });
        });
    }

    private Tool toSdkTool(ToolDefinition definition, ToolBinding<?> binding) {
        var builder = Tool.builder(definition.name(), definition.inputSchema()).description(definition.description());
        binding.output().ifPresent(output -> builder.outputSchema(output.schema().value()));
        return builder.build();
    }

    private CallToolResult toSdkResult(ToolResult<?> result) {
        return sdkResult(result, null);
    }

    CallToolResult toSdkResult(ToolDefinition definition, ToolBinding<?> binding, ToolResult<?> result) {
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(result, "result");
        Optional<?> structured = result.structuredValue();
        if (structured.isPresent()) {
            binding.output().orElseThrow(() -> new IllegalArgumentException("Structured result has no declared output for tool: " + definition.name()));
        }
        return sdkResult(result, structured.orElse(null));
    }

    private CallToolResult sdkResult(ToolResult<?> result, Object structuredContent) {
        Boolean isError = result.isError() ? Boolean.TRUE : null;
        return new CallToolResult(result.content(), structuredContent, isError, null, null);
    }

    private CallToolResult error(String name, Throwable exception) {
        return toSdkResult(ToolResult.error(ToolCatalog.errorText(name, exception)));
    }
}
