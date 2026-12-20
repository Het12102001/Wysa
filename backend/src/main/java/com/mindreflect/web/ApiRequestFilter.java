package com.mindreflect.web;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

public final class ApiRequestFilter extends OncePerRequestFilter {
    private static final int MAX_BYTES = 64 * 1024;
    private static final Set<String> BODY_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private final ObjectMapper json;

    public ApiRequestFilter(ObjectMapper json) { this.json = json; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getServletPath().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = UUID.randomUUID().toString();
        response.setHeader("X-Request-ID", id);
        try (var ignored = MDC.putCloseable("requestId", id)) {
            if (!BODY_METHODS.contains(request.getMethod())) {
                chain.doFilter(request, response);
            } else if (request.getContentLengthLong() > MAX_BYTES) {
                reject(response);
            } else if (request.getContentLengthLong() < 0) {
                byte[] bytes = request.getInputStream().readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) reject(response);
                else chain.doFilter(new BufferedRequest(request, bytes), response);
            } else {
                chain.doFilter(request, response);
            }
        }
    }

    private void reject(HttpServletResponse response) throws IOException {
        response.setStatus(413);
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json");
        json.writeValue(response.getOutputStream(), new ApiError(413, "PAYLOAD_TOO_LARGE", "The request is too large."));
    }

    private static class BufferedRequest extends HttpServletRequestWrapper {
        private final ServletInputStream stream;

        BufferedRequest(HttpServletRequest request, byte[] bytes) {
            super(request);
            var input = new ByteArrayInputStream(bytes);
            stream = new ServletInputStream() {
                @Override public int read() { return input.read(); }
                @Override public int read(byte[] output, int offset, int length) { return input.read(output, offset, length); }
                @Override public boolean isFinished() { return input.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
            };
        }

        @Override public ServletInputStream getInputStream() { return stream; }
        @Override public BufferedReader getReader() { return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8)); }
    }
}
