package dev.mcdevmcp.mcp.transport;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Collections;
import java.util.Objects;

/**
 * Admits only requests that present the server's access token. The SDK's servlet leaves authentication to
 * filters in front of it.
 */
value class BearerTokenFilter implements Filter {
    private final AccessToken token;

    BearerTokenFilter(AccessToken token) {
        this.token = Objects.requireNonNull(token, "token");
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest httpRequest) || !(response instanceof HttpServletResponse httpResponse)) {
            throw new ServletException("The MCP endpoint only serves HTTP");
        }
        if (!token.authorizes(Collections.list(httpRequest.getHeaders("Authorization")))) {
            httpResponse.setHeader("WWW-Authenticate", "Bearer realm=\"mcdev-mcp\"");
            httpResponse.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Missing or invalid bearer token");
            return;
        }
        chain.doFilter(request, response);
    }
}
