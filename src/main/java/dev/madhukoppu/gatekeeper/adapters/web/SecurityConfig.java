package dev.madhukoppu.gatekeeper.adapters.web;

import dev.madhukoppu.gatekeeper.application.GatekeeperProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Two doors, two credentials (architecture.md section 9):
 *  1. /mcp        - API key, ROLE_AGENT, stateless, no CSRF (no cookies involved)
 *  2. /approvals  - human form login, ROLE_APPROVER, session + CSRF; machine credentials rejected with 403
 *  3. everything else: health is public, the rest is denied.
 */
@Configuration
public class SecurityConfig {

    @Bean
    @Order(1)
    SecurityFilterChain mcpChain(HttpSecurity http, GatekeeperProperties props) throws Exception {
        http.securityMatcher("/mcp", "/mcp/**")
            .addFilterBefore(new ApiKeyAuthFilter(props.mcp().apiKeys()), AnonymousAuthenticationFilter.class)
            .authorizeHttpRequests(a -> a.anyRequest().hasRole("AGENT"))
            .csrf(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(r -> r.disable())
            .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain approverChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/approvals", "/approvals/**", "/login", "/logout", "/")
            .addFilterBefore(new AgentCredentialRejectFilter(), UsernamePasswordAuthenticationFilter.class)
            .authorizeHttpRequests(a -> a
                    .requestMatchers("/login").permitAll()
                    .anyRequest().hasRole("APPROVER"))
            .formLogin(f -> f.defaultSuccessUrl("/approvals", true))
            .logout(l -> l.logoutSuccessUrl("/login?logout"))
            .headers(h -> h
                    .contentSecurityPolicy(c -> c.policyDirectives("default-src 'self'; style-src 'self' 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'"))
                    .frameOptions(f -> f.deny()));
        return http.build();
    }

    @Bean
    @Order(3)
    SecurityFilterChain defaultChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(a -> a
                    .requestMatchers("/actuator/health", "/actuator/health/**", "/error").permitAll()
                    .anyRequest().denyAll())
            .csrf(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService approverUsers(GatekeeperProperties props) {
        var a = props.approver();
        if (a.passwordHash() == null || a.passwordHash().isBlank()) {
            throw new IllegalStateException("gatekeeper.approver.password-hash must be set (e.g. {bcrypt}$2a$10$...)");
        }
        return new InMemoryUserDetailsManager(User.withUsername(a.username()).password(a.passwordHash()).roles("APPROVER").build());
    }
}
