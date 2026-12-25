package io.cryptoatlas.server;

import io.cryptoatlas.server.Accounts.Known;
import io.cryptoatlas.server.Accounts.Role;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Who is behind a request.
 *
 * @see Doorkeeper
 */
final class SignedIn extends AbstractAuthenticationToken {

    static final String THIS_COMPUTER = "this computer";

    private final Long account;
    private final String name;
    private final Role role;

    private SignedIn(Long account, String name, Role role) {
        super(AuthorityUtils.createAuthorityList("ROLE_" + role.name()));
        this.account = account;
        this.name = name;
        this.role = role;
        setAuthenticated(true);
    }

    static SignedIn person(Known known) {
        return new SignedIn(known.id(), known.name(), known.role());
    }

    /** A program with an access token. It can only read, whatever its owner may do. */
    static SignedIn program(Known owner) {
        return new SignedIn(null, owner.name() + " (access token)", Role.VIEWER);
    }

    /** Whoever sits at this computer, as long as there are no accounts. */
    static SignedIn owner() {
        return new SignedIn(null, THIS_COMPUTER, Role.ADMIN);
    }

    /** Null when nobody is signed in, and for programs and the computer's owner, which have no account of their own. */
    static Long account() {
        return SecurityContextHolder.getContext().getAuthentication() instanceof SignedIn s ? s.account : null;
    }

    /** The name for the audit log. Work that nobody asked for just now, such as a finished scan, is Crypto Atlas's own. */
    static String who() {
        return SecurityContextHolder.getContext().getAuthentication() instanceof SignedIn s ? s.name : "Crypto Atlas";
    }

    Role role() {
        return role;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public Object getPrincipal() {
        return name;
    }

    @Override
    public Object getCredentials() {
        return null;
    }
}
