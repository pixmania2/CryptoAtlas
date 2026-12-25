package io.cryptoatlas.server;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Keeps other websites out. A page of theirs that is open in the same browser could send requests here, so requests must
 * name this computer, or a name that a team has set up, and come from the app's own pages.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class LocalOnlyFilter extends OncePerRequestFilter {

    private static final Set<String> NAMES = Set.of("localhost", "127.0.0.1", "[::1]");

    private final Set<String> hosts;

    LocalOnlyFilter(Settings settings) {
        hosts = settings.team().hosts().stream().map(h -> h.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    static boolean isThisComputer(String name) {
        return NAMES.contains(name);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader("Origin");
        String site = request.getHeader("Sec-Fetch-Site");
        boolean ownHost = isThisComputer(request.getServerName()) || hosts.contains(request.getServerName().toLowerCase(Locale.ROOT));
        boolean ownPage = (origin == null || isOwn(origin, request)) && !"cross-site".equals(site) || isPlainVisit(request);
        if (!ownHost || !ownPage) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Crypto Atlas answers only its own pages, under the names it knows");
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
            // Compared as text, because behind a TLS proxy the server does not know the port that the browser used.
            String own = URI.create(origin).getRawAuthority();
            return own != null && own.equalsIgnoreCase(request.getHeader("Host"));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Following a link to the app from elsewhere is fine. It reads nothing and changes nothing. */
    private static boolean isPlainVisit(HttpServletRequest request) {
        return request.getMethod().equals("GET") && "navigate".equals(request.getHeader("Sec-Fetch-Mode"))
                && !request.getRequestURI().startsWith("/api/") && !request.getRequestURI().startsWith("/worker/") && !request.getRequestURI().equals("/mcp");
    }
}
