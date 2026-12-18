package com.mindreflect.security;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import jakarta.servlet.http.HttpServletResponse;

import com.mindreflect.web.ApiError;
import tools.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import static com.mindreflect.auth.registration.AuthController.REGISTER_PATH;

@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    private static final String HEALTH_PATH = "/actuator/health";

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper mapper,
            @Value("${app.cors.allowed-origins}") String allowedOrigins) throws Exception {
        var source = corsSource(allowedOrigins);

        return http
                .cors(cors -> cors.configurationSource(source))
                // Registration has no session or authentication cookie. Revisit this for refresh cookies.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> deny(response, mapper))
                        .accessDeniedHandler((request, response, exception) -> deny(response, mapper)))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.POST, REGISTER_PATH).permitAll()
                        .requestMatchers(HttpMethod.GET, HEALTH_PATH).permitAll()
                        .anyRequest().denyAll())
                .build();
    }

    private UrlBasedCorsConfigurationSource corsSource(String allowedOrigins) {
        List<String> origins = Arrays.stream(allowedOrigins.split(",")).map(String::strip)
                .filter(origin -> !origin.isEmpty()).toList();
        if (origins.stream().anyMatch(origin -> origin.contains("*"))) {
            throw new IllegalArgumentException("CORS requires explicit frontend origins.");
        }
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration(REGISTER_PATH, corsPolicy(origins, HttpMethod.POST));
        source.registerCorsConfiguration(HEALTH_PATH, corsPolicy(origins, HttpMethod.GET));
        return source;
    }

    private CorsConfiguration corsPolicy(List<String> origins, HttpMethod method) {
        var configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(origins);
        configuration.setAllowedMethods(List.of(method.name()));
        configuration.setAllowedHeaders(List.of("Content-Type", "Accept"));
        return configuration;
    }

    private void deny(HttpServletResponse response, ObjectMapper mapper) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), new ApiError(403, "ACCESS_DENIED", "Access denied."));
    }
}
