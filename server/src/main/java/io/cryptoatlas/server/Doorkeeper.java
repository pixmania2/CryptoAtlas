package io.cryptoatlas.server;

import io.cryptoatlas.server.Accounts.Known;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.util.Optional;

/**
 * Finds out who is behind each request. The account is read again every time, so a changed role, a new password or a
 * removed account counts at once.
 *
 * <p>Without any accounts, whoever sits at this computer may do everything and everybody else nothing.
 */
final class Doorkeeper extends OncePerRequestFilter {

    private static final String ACCOUNT = "atlas.account";
    private static final String STAMP = "atlas.stamp";

    private final Accounts accounts;

    Doorkeeper(Accounts accounts) {
        this.accounts = accounts;
    }

    /** Opens a session. The old one ends, so that an id that somebody planted before the sign-in is worth nothing. */
    static void open(HttpServletRequest request, Known known) {
        close(request);
        HttpSession session = request.getSession(true);
        session.setAttribute(ACCOUNT, known.id());
        session.setAttribute(STAMP, known.stamp());
    }

    static void close(HttpServletRequest request) {
        HttpSession old = request.getSession(false);
        if (old != null) {
            old.invalidate();
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (path.startsWith("/api/") || path.equals("/mcp")) {
            who(request).ifPresent(s -> {
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(s);
                SecurityContextHolder.setContext(context);
            });
        }
        chain.doFilter(request, response);
    }

    private Optional<SignedIn> who(HttpServletRequest request) throws IOException {
        String shown = request.getHeader("Authorization");
        if (shown != null && shown.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return accounts.byToken(shown.substring(7).strip()).map(SignedIn::program);
        }
        HttpSession session = request.getSession(false);
        if (session != null && session.getAttribute(ACCOUNT) instanceof Long id) {
            Optional<Known> known = accounts.known(id).filter(k -> k.stamp().equals(session.getAttribute(STAMP)));
            if (known.isPresent()) {
                return known.map(SignedIn::person);
            }
        }
        boolean here = InetAddress.ofLiteral(request.getRemoteAddr()).isLoopbackAddress() && LocalOnlyFilter.isThisComputer(request.getServerName());
        return here && !accounts.any() ? Optional.of(SignedIn.owner()) : Optional.empty();
    }
}
