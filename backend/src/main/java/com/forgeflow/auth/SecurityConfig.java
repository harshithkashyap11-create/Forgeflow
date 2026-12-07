package com.forgeflow.auth;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@Configuration(proxyBeanMethods = false)
class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) {
        var csrfTokens = new CookieCsrfTokenRepository();
        csrfTokens.setHeaderName("X-CSRF-TOKEN");
        csrfTokens.setCookieCustomizer(cookie -> cookie.sameSite("Strict"));
        var unauthorized = new HttpStatusEntryPoint(UNAUTHORIZED);

        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                // Each Basic request authenticates independently. Keep its browser CSRF token
                // across those requests while continuing to require it for unsafe methods.
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens)
                        .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
                .httpBasic(basic -> basic.authenticationEntryPoint(unauthorized))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler((request, response, failure) -> {
                            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.getWriter().write("""
                                    {"code":"ACCESS_DENIED","message":"Access denied. Check your role or sign in again."}
                                    """);
                        }))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/index.html", "/assets/**", "/favicon.svg", "/api/v1/health").permitAll()
                        .requestMatchers("/api/v1/workforce", "/api/v1/workforce/**").hasRole("MANAGER")
                        .requestMatchers("/api/v1/assignments", "/api/v1/assignments/**",
                                "/api/v1/cutting-plans/**").hasAnyRole("MANAGER", "SUPERVISOR")
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .build();
    }

    @Bean
    BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService planningAccounts(BCryptPasswordEncoder encoder,
            @Value("${forgeflow.auth.manager-password}") String managerPassword,
            @Value("${forgeflow.auth.supervisor-password}") String supervisorPassword,
            @Value("${forgeflow.auth.worker-password}") String workerPassword) {
        return new InMemoryUserDetailsManager(
                User.withUsername("manager").password(encode(encoder, managerPassword)).roles("MANAGER").build(),
                User.withUsername("supervisor").password(encode(encoder, supervisorPassword)).roles("SUPERVISOR").build(),
                User.withUsername("worker").password(encode(encoder, workerPassword)).roles("WORKER").build());
    }

    private String encode(BCryptPasswordEncoder encoder, String password) {
        if (password.isBlank()) {
            throw new IllegalArgumentException("ForgeFlow account passwords must be set.");
        }
        return encoder.encode(password);
    }
}
