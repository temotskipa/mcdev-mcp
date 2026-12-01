package dev.mcdevmcp.mcp.transport;

import io.modelcontextprotocol.server.transport.HeaderAccessor;
import jakarta.servlet.http.HttpServletRequest;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * The headers of a servlet request, as the SDK's header validators read them.
 */
value record ServletHeaders(HttpServletRequest request) implements HeaderAccessor {
    ServletHeaders {
        Objects.requireNonNull(request, "request");
    }

    @Override
    public List<String> getHeader(String name) {
        return Collections.list(request.getHeaders(name));
    }

    @Override
    public List<String> getHeaderNames() {
        return Collections.list(request.getHeaderNames());
    }
}
