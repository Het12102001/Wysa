package com.mindreflect.security;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.mindreflect.auth.session.SessionAccess;
import com.mindreflect.web.ApiError;
import com.mindreflect.web.ApiRequestFilter;
import tools.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

import static com.mindreflect.auth.registration.AuthController.REGISTER_PATH;
import static com.mindreflect.security.AuthRoutes.*;

@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    private static final String HEALTH_PATH = "/actuator/health";
    private static final String[] SESSION_PATHS = {LOGIN, REFRESH, LOGOUT};
    private static final String CONVERSATIONS = "/api/v1/conversations";
    private static final String CONVERSATION_DETAIL = CONVERSATIONS + "/{conversationId}";
    private static final String MESSAGE_PATH = CONVERSATION_DETAIL + "/messages";
    private static final String ANALYSIS_PATH = CONVERSATION_DETAIL + "/analysis";
    private static final String MOODS = "/api/v1/moods";
    private static final String TODAY_MOOD = MOODS + "/today";
    private static final String MOOD_SUMMARY = MOODS + "/summary";
    private static final String MOOD_ENTRY = MOODS + "/{id}";
    private static final String WEEKLY = "/api/v1/reports/weekly";
    private static final String WEEKLY_AVAILABILITY = WEEKLY + "/availability";
    private static final String WEEKLY_GENERATE = WEEKLY + "/generate";
    private static final String WEEKLY_DETAIL = WEEKLY + "/{id}";
    private static final String WEEKLY_RETRY = WEEKLY_DETAIL + "/retry";
    private static final String WEEKLY_FEEDBACK = WEEKLY_DETAIL + "/feedback";
    private static final String WEEKLY_EVENTS = WEEKLY_DETAIL + "/events";
    private static final String MONTHLY = "/api/v1/reports/monthly";
    private static final String MONTHLY_AVAILABILITY = MONTHLY + "/availability";
    private static final String MONTHLY_GENERATE = MONTHLY + "/generate";
    private static final String MONTHLY_DETAIL = MONTHLY + "/{id}";
    private static final String MONTHLY_RETRY = MONTHLY_DETAIL + "/retry";
    private static final String MONTHLY_FEEDBACK = MONTHLY_DETAIL + "/feedback";
    private static final String MONTHLY_EVENTS = MONTHLY_DETAIL + "/events";
    private static final String NOTIFICATIONS = "/api/v1/notifications";
    private static final String NOTIFICATION_COUNT = NOTIFICATIONS + "/unread-count";
    private static final String NOTIFICATION_READ = NOTIFICATIONS + "/{id}/read";
    private static final String NOTIFICATION_READ_ALL = NOTIFICATIONS + "/read-all";
    private static final String NOTIFICATION_OPEN = NOTIFICATIONS + "/{id}/open";
    private static final String NOTIFICATION_ATTRIBUTED = NOTIFICATIONS + "/{id}/report-opened";
    private static final String NOTIFICATION_PREFERENCES = NOTIFICATIONS + "/preferences";
    private static final String ANALYTICS_PREFERENCE = CURRENT_USER + "/analytics-preference";
    private static final String ADMIN = "/api/v1/admin/**";

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper mapper, SessionAccess sessionAccess,
            Environment environment, @Value("${app.auth.cookie-secure}") boolean secureCookie,
            @Value("${app.cors.allowed-origins}") String allowedOrigins) throws Exception {
        List<String> origins = Arrays.stream(allowedOrigins.split(",")).map(String::strip)
                .filter(origin -> !origin.isEmpty()).toList();
        origins.forEach(this::requireExplicitOrigin);
        if (environment.acceptsProfiles(Profiles.of("prod")) && (!secureCookie || origins.isEmpty()
                || origins.stream().anyMatch(origin -> !origin.startsWith("https://")))) {
            throw new IllegalArgumentException("Production authentication requires secure cookies and explicit HTTPS origins.");
        }
        var patterns = PathPatternRequestMatcher.withDefaults();
        var adminRoutes = patterns.matcher(ADMIN);
        var privateRoutes = new OrRequestMatcher(
                patterns.matcher(HttpMethod.GET, CURRENT_USER),
                patterns.matcher(HttpMethod.DELETE, CURRENT_USER),
                patterns.matcher(HttpMethod.GET, PREFERENCES),
                patterns.matcher(HttpMethod.PUT, PREFERENCES),
                patterns.matcher(HttpMethod.PATCH, PREFERENCES),
                patterns.matcher(HttpMethod.GET, CONSENTS),
                patterns.matcher(HttpMethod.POST, CONSENTS),
                patterns.matcher(HttpMethod.GET, EMAIL_VERIFICATION),
                patterns.matcher(HttpMethod.POST, EMAIL_VERIFICATION),
                patterns.matcher(HttpMethod.GET, CONVERSATIONS),
                patterns.matcher(HttpMethod.POST, CONVERSATIONS),
                patterns.matcher(HttpMethod.GET, CONVERSATION_DETAIL),
                patterns.matcher(HttpMethod.PATCH, CONVERSATION_DETAIL),
                patterns.matcher(HttpMethod.DELETE, CONVERSATION_DETAIL),
                patterns.matcher(HttpMethod.GET, MESSAGE_PATH),
                patterns.matcher(HttpMethod.POST, MESSAGE_PATH),
                patterns.matcher(HttpMethod.GET, ANALYSIS_PATH),
                patterns.matcher(HttpMethod.POST, ANALYSIS_PATH),
                patterns.matcher(HttpMethod.GET, MOODS),
                patterns.matcher(HttpMethod.GET, TODAY_MOOD),
                patterns.matcher(HttpMethod.PUT, TODAY_MOOD),
                patterns.matcher(HttpMethod.GET, MOOD_SUMMARY),
                patterns.matcher(HttpMethod.DELETE, MOOD_ENTRY),
                patterns.matcher(HttpMethod.GET, WEEKLY),
                patterns.matcher(HttpMethod.GET, WEEKLY_AVAILABILITY),
                patterns.matcher(HttpMethod.POST, WEEKLY_GENERATE),
                patterns.matcher(HttpMethod.GET, WEEKLY_DETAIL),
                patterns.matcher(HttpMethod.POST, WEEKLY_RETRY),
                patterns.matcher(HttpMethod.PUT, WEEKLY_FEEDBACK),
                patterns.matcher(HttpMethod.POST, WEEKLY_EVENTS),
                patterns.matcher(HttpMethod.GET, MONTHLY),
                patterns.matcher(HttpMethod.GET, MONTHLY_AVAILABILITY),
                patterns.matcher(HttpMethod.POST, MONTHLY_GENERATE),
                patterns.matcher(HttpMethod.GET, MONTHLY_DETAIL),
                patterns.matcher(HttpMethod.POST, MONTHLY_RETRY),
                patterns.matcher(HttpMethod.PUT, MONTHLY_FEEDBACK),
                patterns.matcher(HttpMethod.POST, MONTHLY_EVENTS),
                patterns.matcher(HttpMethod.GET, NOTIFICATIONS),
                patterns.matcher(HttpMethod.GET, NOTIFICATION_COUNT),
                patterns.matcher(HttpMethod.PATCH, NOTIFICATION_READ),
                patterns.matcher(HttpMethod.PATCH, NOTIFICATION_READ_ALL),
                patterns.matcher(HttpMethod.POST, NOTIFICATION_OPEN),
                patterns.matcher(HttpMethod.POST, NOTIFICATION_ATTRIBUTED),
                patterns.matcher(HttpMethod.GET, NOTIFICATION_PREFERENCES),
                patterns.matcher(HttpMethod.PUT, NOTIFICATION_PREFERENCES),
                patterns.matcher(HttpMethod.GET, ANALYTICS_PREFERENCE),
                patterns.matcher(HttpMethod.PUT, ANALYTICS_PREFERENCE));

        return http
                .cors(cors -> cors.configurationSource(corsSource(origins)))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'; base-uri 'none'"))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .frameOptions(frame -> frame.deny())
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", "camera=(), microphone=(), geolocation=()")))
                // Cookie-changing requests require exact Origin, a custom header, and JSON.
                .csrf(AbstractHttpConfigurer::disable)
                .addFilterBefore(new ApiRequestFilter(mapper), CsrfFilter.class)
                .addFilterBefore(authRequestGuard(origins, mapper), CsrfFilter.class)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .oauth2ResourceServer(server -> server
                        .authenticationEntryPoint((request, response, failure) -> requireAuthentication(response, mapper))
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(token -> {
                            String role = token.getClaimAsString("role");
                            if (!sessionAccess.allows(UUID.fromString(token.getSubject()),
                                    UUID.fromString(token.getClaimAsString("sid")), role, token.getIssuedAt())) {
                                throw new OAuth2AuthenticationException(new OAuth2Error("invalid_token"));
                            }
                            return new JwtAuthenticationToken(token, List.of(new SimpleGrantedAuthority("ROLE_" + role)),
                                    token.getSubject());
                        })))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> {
                            if (privateRoutes.matches(request) || adminRoutes.matches(request)) {
                                requireAuthentication(response, mapper);
                            } else {
                                writeError(response, mapper, 403, "ACCESS_DENIED", "Access denied.");
                            }
                        })
                        .accessDeniedHandler((request, response, failure) ->
                                writeError(response, mapper, 403, "ACCESS_DENIED", "Access denied.")))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.POST, REGISTER_PATH, LOGIN, REFRESH, LOGOUT, VERIFY_EMAIL,
                                FORGOT_PASSWORD, RESET_PASSWORD).permitAll()
                        .requestMatchers(HttpMethod.GET, HEALTH_PATH).permitAll()
                        .requestMatchers(adminRoutes).hasRole("ADMIN")
                        .requestMatchers(privateRoutes).authenticated()
                        .anyRequest().denyAll())
                .build();
    }

    private void requireExplicitOrigin(String origin) {
        URI uri = URI.create(origin);
        if (uri.getHost() == null || !List.of("http", "https").contains(uri.getScheme()) || origin.contains("*")
                || uri.getRawUserInfo() != null || !uri.getRawPath().isEmpty()
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("CORS requires explicit HTTP or HTTPS frontend origins.");
        }
    }

    private UrlBasedCorsConfigurationSource corsSource(List<String> origins) {
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration(HEALTH_PATH, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(CURRENT_USER, corsPolicy(origins, true, HttpMethod.GET, HttpMethod.DELETE));
        source.registerCorsConfiguration(PREFERENCES, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.PUT, HttpMethod.PATCH));
        source.registerCorsConfiguration(CONSENTS, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.POST));
        source.registerCorsConfiguration(EMAIL_VERIFICATION, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.POST));
        source.registerCorsConfiguration(VERIFY_EMAIL, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(FORGOT_PASSWORD, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(RESET_PASSWORD, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(REGISTER_PATH, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(CONVERSATIONS, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.POST));
        source.registerCorsConfiguration(CONVERSATION_DETAIL, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.PATCH, HttpMethod.DELETE));
        source.registerCorsConfiguration(MESSAGE_PATH, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.POST));
        source.registerCorsConfiguration(ANALYSIS_PATH, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.POST));
        source.registerCorsConfiguration(MOODS, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(TODAY_MOOD, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.PUT));
        source.registerCorsConfiguration(MOOD_SUMMARY, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(MOOD_ENTRY, corsPolicy(origins, false, HttpMethod.DELETE));
        source.registerCorsConfiguration(WEEKLY, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(WEEKLY_AVAILABILITY, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(WEEKLY_GENERATE, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(WEEKLY_DETAIL, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(WEEKLY_RETRY, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(WEEKLY_FEEDBACK, corsPolicy(origins, false, HttpMethod.PUT));
        source.registerCorsConfiguration(WEEKLY_EVENTS, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(MONTHLY, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(MONTHLY_AVAILABILITY, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(MONTHLY_GENERATE, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(MONTHLY_DETAIL, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(MONTHLY_RETRY, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(MONTHLY_FEEDBACK, corsPolicy(origins, false, HttpMethod.PUT));
        source.registerCorsConfiguration(MONTHLY_EVENTS, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(NOTIFICATIONS, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(NOTIFICATION_COUNT, corsPolicy(origins, false, HttpMethod.GET));
        source.registerCorsConfiguration(NOTIFICATION_READ, corsPolicy(origins, false, HttpMethod.PATCH));
        source.registerCorsConfiguration(NOTIFICATION_READ_ALL, corsPolicy(origins, false, HttpMethod.PATCH));
        source.registerCorsConfiguration(NOTIFICATION_OPEN, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(NOTIFICATION_ATTRIBUTED, corsPolicy(origins, false, HttpMethod.POST));
        source.registerCorsConfiguration(NOTIFICATION_PREFERENCES, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.PUT));
        source.registerCorsConfiguration(ANALYTICS_PREFERENCE, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.PUT));
        source.registerCorsConfiguration(ADMIN, corsPolicy(origins, false, HttpMethod.GET, HttpMethod.PATCH));
        for (String path : SESSION_PATHS) {
            source.registerCorsConfiguration(path, corsPolicy(origins, true, HttpMethod.POST));
        }
        return source;
    }

    private CorsConfiguration corsPolicy(List<String> origins, boolean credentials, HttpMethod... methods) {
        var configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(origins);
        configuration.setAllowedMethods(Arrays.stream(methods).map(HttpMethod::name).toList());
        configuration.setAllowedHeaders(List.of(HttpHeaders.CONTENT_TYPE, HttpHeaders.ACCEPT, HttpHeaders.AUTHORIZATION,
                CSRF_HEADER, "Idempotency-Key"));
        configuration.setAllowCredentials(credentials);
        configuration.setExposedHeaders(List.of(HttpHeaders.RETRY_AFTER, "X-Request-ID"));
        return configuration;
    }

    private OncePerRequestFilter authRequestGuard(List<String> origins, ObjectMapper mapper) {
        var patterns = PathPatternRequestMatcher.withDefaults();
        var cookieMutation = new OrRequestMatcher(
                patterns.matcher(HttpMethod.POST, "/api/v1/auth/**"),
                patterns.matcher(HttpMethod.DELETE, CURRENT_USER));
        return new OncePerRequestFilter() {
            @Override
            protected boolean shouldNotFilter(HttpServletRequest request) {
                return !cookieMutation.matches(request);
            }

            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                String origin = request.getHeader(HttpHeaders.ORIGIN);
                if (origin == null || !origins.contains(origin) || !"1".equals(request.getHeader(CSRF_HEADER))) {
                    writeError(response, mapper, 403, "CSRF_REJECTED", "The request could not be verified.");
                    return;
                }
                if (!isJson(request.getContentType())) {
                    writeError(response, mapper, 415, "UNSUPPORTED_MEDIA_TYPE", "Send an application/json request.");
                    return;
                }
                chain.doFilter(request, response);
            }
        };
    }

    private boolean isJson(String value) {
        try {
            return value != null && MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(value));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private void requireAuthentication(HttpServletResponse response, ObjectMapper mapper) throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        writeError(response, mapper, 401, "AUTHENTICATION_REQUIRED", "Sign in to continue.");
    }

    private void writeError(HttpServletResponse response, ObjectMapper mapper, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), new ApiError(status, code, message));
    }
}
