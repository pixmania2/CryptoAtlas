package io.cryptoatlas.server;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.NullSecurityContextRepository;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

/** Which role each request needs. What is not named here needs an administrator. */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    /** These only work something out. They are sent as POST because the question is too long for an address. */
    private static final String[] QUESTIONS = {"/api/exposure", "/api/plan", "/api/scans/*/findings/*/scores"};

    @Bean
    SecurityFilterChain access(HttpSecurity http, Accounts accounts, JsonMapper json) throws Exception {
        return http
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/worker/**").permitAll() // workers show a token of their own, see WorkerApi
                        .requestMatchers("/api/session").permitAll()
                        .requestMatchers("/api/session/**", "/api/tokens/**", "/mcp").hasRole("VIEWER")
                        .requestMatchers("/api/accounts/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/**").hasRole("VIEWER")
                        .requestMatchers(HttpMethod.POST, QUESTIONS).hasRole("VIEWER")
                        .requestMatchers(HttpMethod.POST, "/api/applications").hasRole("ADMIN") // reads any folder of this computer
                        .requestMatchers(HttpMethod.DELETE, "/api/applications/*").hasRole("ADMIN")
                        .requestMatchers("/api/applications/*/**", "/api/scans/**", "/api/fixes/**", "/api/replays/**", "/api/plans/**",
                                "/api/assumptions").hasRole("EDITOR")
                        .requestMatchers("/api/**").hasRole("ADMIN")
                        .anyRequest().permitAll()) // the web app itself, which holds no data
                .addFilterBefore(new Doorkeeper(accounts), AnonymousAuthenticationFilter.class)
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((request, response, x) -> answer(response, json, HttpStatus.UNAUTHORIZED, "Sign in first."))
                        .accessDeniedHandler((request, response, x) -> answer(response, json, HttpStatus.FORBIDDEN,
                                "Your role does not allow this. An administrator can change it.")))
                // Doorkeeper asks the database each time. A remembered answer would outlive a removed account.
                .securityContext(c -> c.securityContextRepository(new NullSecurityContextRepository()))
                // Doorkeeper opens a new session at each sign-in. Spring would change its id on every request.
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.NEVER).sessionFixation(f -> f.none()))
                // LocalOnlyFilter refuses requests that another website's page sends, and the cookie stays home as well.
                .csrf(AbstractHttpConfigurer::disable)
                .headers(AbstractHttpConfigurer::disable) // LocalOnlyFilter sets them
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .build();
    }

    @Bean
    static RoleHierarchy roles() {
        return RoleHierarchyImpl.fromHierarchy("ROLE_ADMIN > ROLE_EDITOR\nROLE_EDITOR > ROLE_VIEWER");
    }

    /** Keeps Spring from making up a user with a password in the log. Doorkeeper does this work. */
    @Bean
    UserDetailsService none() {
        return name -> {
            throw new UsernameNotFoundException(name);
        };
    }

    /** With other names than this computer's own, there is a TLS connection in front, so the cookie may insist on it. */
    @Bean
    ServletContextInitializer cookie(Settings settings) {
        return context -> context.getSessionCookieConfig().setSecure(!settings.team().hosts().isEmpty());
    }

    private static void answer(HttpServletResponse response, JsonMapper json, HttpStatus status, String text) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        if (status == HttpStatus.UNAUTHORIZED) {
            response.setHeader("WWW-Authenticate", "Bearer");
        }
        json.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(status, text));
    }
}
