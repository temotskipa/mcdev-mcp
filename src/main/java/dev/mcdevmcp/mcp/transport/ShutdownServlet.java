package dev.mcdevmcp.mcp.transport;

import io.modelcontextprotocol.server.transport.ServerHttpHeaderValidator;
import io.modelcontextprotocol.server.transport.ServerTransportSecurityException;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.Objects;

/**
 * Stops the server at the request of a client that holds the access token, as {@code mcdev-mcp stop} asks
 * before an upgrade replaces the files the server runs from. It refuses what the MCP endpoint refuses: other
 * host names and requests from web pages.
 */
value class ShutdownServlet implements Servlet {
    private final ServerHttpHeaderValidator validator;
    private final Runnable stop;

    ShutdownServlet(ServerHttpHeaderValidator validator, Runnable stop) {
        this.validator = Objects.requireNonNull(validator, "validator");
        this.stop = Objects.requireNonNull(stop, "stop");
    }

    @Override
    public void init(ServletConfig config) {
        // Nothing to configure.
    }

    @Override
    public @Nullable ServletConfig getServletConfig() {
        return null;
    }

    @Override
    public void service(ServletRequest request, ServletResponse response) throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest httpRequest) || !(response instanceof HttpServletResponse httpResponse)) {
            throw new ServletException("The shutdown endpoint only serves HTTP");
        }
        try {
            validator.validate(new ServletHeaders(httpRequest));
        } catch (ServerTransportSecurityException refused) {
            httpResponse.sendError(refused.getStatusCode(), refused.getMessage());
            return;
        }
        if (!httpRequest.getMethod().equals("POST")) {
            httpResponse.setHeader("Allow", "POST");
            httpResponse.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
            return;
        }
        httpResponse.setStatus(HttpServletResponse.SC_ACCEPTED);
        httpResponse.setContentLength(0);
        httpResponse.flushBuffer();
        stop.run();
    }

    @Override
    public String getServletInfo() {
        return "Stops the mcdev-mcp HTTP server";
    }

    @Override
    public void destroy() {
        // Nothing to release.
    }
}
