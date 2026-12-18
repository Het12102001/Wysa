package com.mindreflect.security;

public final class AuthRoutes {
    public static final String LOGIN = "/api/v1/auth/login";
    public static final String REFRESH = "/api/v1/auth/refresh";
    public static final String LOGOUT = "/api/v1/auth/logout";
    public static final String CURRENT_USER = "/api/v1/users/me";
    public static final String PREFERENCES = CURRENT_USER + "/preferences";
    public static final String CONSENTS = CURRENT_USER + "/consents";
    public static final String CSRF_HEADER = "X-MindReflect-CSRF";

    private AuthRoutes() {
    }
}
