package io.cryptoatlas.server;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.Set;

/**
 * Keeps other websites out. The server listens on this computer only, but a page open in the same browser could still
 * send requests to it, so requests must name this computer and come from the app's own pages.
 */
@Component
class LocalOnlyFilter extends OncePerRequestFilter {

    private static final Set<String> NAMES = Set.of("localhost", "127.0.0.1", "[::1]");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader("Origin");
        String site = request.getHeader("Sec-Fetch-Site");
        boolean ownHost = NAMES.contains(request.getServerName());
        boolean ownPage = (origin == null || isOwn(origin, request)) && !"cross-site".equals(site) || isPlainVisit(request);
        if (!ownHost || !ownPage) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Crypto Atlas answers only its own pages on this computer");
            return;
        }
        response.setHeader("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
                + "object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "no-referrer");
        chain.doFilter(request, response);
    }

    private static boolean isOwn(String origin, HttpServletRequest request) {
        try {
            URI uri = URI.create(origin);
            return uri.getHost() != null && uri.getHost().equals(request.getServerName()) && uri.getPort() == request.getServerPort();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Following a link to the app from elsewhere is fine. It reads nothing and changes nothing. */
    private static boolean isPlainVisit(HttpServletRequest request) {
        return request.getMethod().equals("GET") && "navigate".equals(request.getHeader("Sec-Fetch-Mode"))
                && !request.getRequestURI().startsWith("/api/") && !request.getRequestURI().startsWith("/worker/");
    }
}
