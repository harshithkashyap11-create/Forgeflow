package com.forgeflow.auth;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;

import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@Configuration(proxyBeanMethods = false)
class SecurityConfig {
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
    SecurityFilterChain securityFilterChain(HttpSecurity http, JdbcTemplate jdbc) {
        var csrfTokens = new CookieCsrfTokenRepository();
        csrfTokens.setHeaderName("X-CSRF-TOKEN");
        csrfTokens.setCookieCustomizer(cookie -> cookie.sameSite("Strict"));
        var unauthorized = new HttpStatusEntryPoint(UNAUTHORIZED);

        var browserSessions = new BrowserSessionGuard(jdbc);
        var rotateCsrf = new CsrfAuthenticationStrategy(csrfTokens);
        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.logoutUrl("/api/v1/session/logout")
                        .deleteCookies("JSESSIONID")
                        .logoutSuccessHandler((request, response, auth) -> response.setStatus(HttpServletResponse.SC_NO_CONTENT)))
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens)
                        .sessionAuthenticationStrategy((auth, request, response) -> {
                            if (request.getRequestURI().equals(request.getContextPath() + "/api/v1/session/login"))
                                rotateCsrf.onAuthentication(auth, request, response);
                        }))
                .formLogin(form -> form.loginPage("/").loginProcessingUrl("/api/v1/session/login")
                        .successHandler((request, response, auth) -> browserSessions.signedIn(request, response, auth.getName()))
                        .failureHandler((request, response, failure) -> response.setStatus(HttpServletResponse.SC_UNAUTHORIZED)))
                .addFilterAfter(browserSessions, BasicAuthenticationFilter.class)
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
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/", "/index.html", "/assets/**", "/favicon.svg", "/api/v1/health", "/api/v1/session/csrf").permitAll()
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
    UserDetailsService planningAccounts(JdbcTemplate jdbc) {
        return username -> jdbc.query(
                "SELECT username, password_hash, role, enabled FROM employee_accounts WHERE username = ?",
                (row, index) -> User.withUsername(row.getString("username"))
                        .password(row.getString("password_hash"))
                        .roles(row.getString("role"))
                        .disabled(row.getInt("enabled") != 1).build(), username)
                .stream().findFirst().orElseThrow(() -> new UsernameNotFoundException("Unknown account"));
    }
}
