package io.cryptoatlas.server;

import io.cryptoatlas.server.Accounts.Account;
import io.cryptoatlas.server.Accounts.Known;
import io.cryptoatlas.server.Accounts.Role;
import io.cryptoatlas.server.Accounts.Token;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Signing in and out, and the accounts of a team. */
@RestController
@RequestMapping("/api")
class AccountApi {

    /**
     * @param team whether there are accounts, so that people have to sign in
     * @param name who is signed in, or null
     */
    record Session(boolean team, String name, Role role) {
    }

    record Credentials(String name, String password) {
    }

    record NewAccount(String name, String password, Role role) {
    }

    record Change(Role role, String password) {
    }

    record NewPassword(String old, String fresh) {
    }

    record NewToken(String name) {
    }

    /** @param token the token itself, which is shown only now */
    record Made(String token) {
    }

    private final Accounts accounts;
    private final Audit audit;

    AccountApi(Accounts accounts, Audit audit) {
        this.accounts = accounts;
        this.audit = audit;
    }

    @GetMapping("/session")
    Session session() {
        return SecurityContextHolder.getContext().getAuthentication() instanceof SignedIn s
                ? new Session(accounts.any(), s.getName(), s.role()) : new Session(accounts.any(), null, null);
    }

    @PostMapping("/session")
    Session signIn(@RequestBody Credentials shown, HttpServletRequest request) {
        Known known = accounts.signIn(shown.name, shown.password);
        Doorkeeper.open(request, known);
        SecurityContextHolder.getContext().setAuthentication(SignedIn.person(known));
        audit.write("signed in", "", "");
        return session();
    }

    @DeleteMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(HttpServletRequest request) {
        Doorkeeper.close(request);
    }

    /** A new password ends all sessions of the account, so this one is opened again. */
    @PutMapping("/session/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void password(@RequestBody NewPassword wanted, HttpServletRequest request) {
        long id = own();
        accounts.signIn(accounts.known(id).orElseThrow().name(), wanted.old);
        accounts.change(id, null, wanted.fresh == null ? "" : wanted.fresh);
        Doorkeeper.open(request, accounts.known(id).orElseThrow());
    }

    @GetMapping("/accounts")
    List<Account> all() {
        return accounts.all();
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    Account add(@RequestBody NewAccount wanted, HttpServletRequest request) {
        boolean first = !accounts.any();
        Account added = accounts.add(wanted.name, wanted.password, wanted.role);
        if (first) {
            Doorkeeper.open(request, accounts.known(added.id()).orElseThrow()); // or whoever turned the login on would be locked out
        }
        return added;
    }

    @PutMapping("/accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(@PathVariable long id, @RequestBody Change wanted) {
        accounts.change(id, wanted.role, wanted.password);
    }

    @DeleteMapping("/accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable long id) {
        accounts.remove(id);
    }

    @GetMapping("/tokens")
    List<Token> tokens() {
        Long id = SignedIn.account();
        return id == null ? List.of() : accounts.tokens(id);
    }

    @PostMapping("/tokens")
    @ResponseStatus(HttpStatus.CREATED)
    Made token(@RequestBody NewToken wanted) {
        return new Made(accounts.addToken(own(), wanted.name));
    }

    @DeleteMapping("/tokens/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeToken(@PathVariable long id) {
        accounts.removeToken(own(), id);
    }

    private static long own() {
        Long id = SignedIn.account();
        if (id == null) {
            throw Problem.conflict("This needs an account of your own.");
        }
        return id;
    }
}
