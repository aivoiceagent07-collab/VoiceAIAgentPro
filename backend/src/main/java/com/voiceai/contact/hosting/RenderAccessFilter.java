package com.voiceai.contact.hosting;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Component
@Profile("render")
@Order(20)
class RenderAccessFilter extends OncePerRequestFilter {
    static final String COOKIE_NAME = "__Host-voiceai";
    private static final String LOGIN = "/private-access/login";
    private static final String LOGOUT = "/private-access/logout";
    private static final int ITERATIONS = 600_000;
    private static final int LOGIN_BURST = 4;
    private static final int MAX_SESSIONS = 16;

    private final SecureRandom random = new SecureRandom();
    private final byte[] salt;
    private final byte[] passwordHash;
    private final long sessionSeconds;
    private final Map<String, PrivateAccessSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> expiryTasks = new HashMap<>();
    private final ScheduledThreadPoolExecutor expiration = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "private-access-expiration");
        thread.setDaemon(true);
        return thread;
    });
    private double loginTokens = LOGIN_BURST;
    private long lastLoginCheck = System.nanoTime();

    RenderAccessFilter(@Value("${PROTOTYPE_ACCESS_PASSWORD_HASH:}") String verifier,
                       @Value("${PROTOTYPE_ACCESS_SESSION_SECONDS:14400}") long sessionSeconds) {
        Verifier parsed = readVerifier(verifier);
        salt = parsed.salt();
        passwordHash = parsed.digest();
        if (sessionSeconds < 60 || sessionSeconds > 43_200) {
            throw new IllegalStateException("PROTOTYPE_ACCESS_SESSION_SECONDS must be between 60 and 43200");
        }
        this.sessionSeconds = sessionSeconds;
        expiration.setRemoveOnCancelPolicy(true);
    }

    static Verifier readVerifier(String encoded) {
        try {
            String[] fields = encoded.split(":", -1);
            if (fields.length != 3 || !"pbkdf2-sha256".equals(fields[0])) throw new IllegalArgumentException();
            byte[] salt = Base64.getDecoder().decode(fields[1]);
            byte[] digest = Base64.getDecoder().decode(fields[2]);
            if (salt.length != 16 || digest.length != 32) throw new IllegalArgumentException();
            return new Verifier(salt, digest);
        } catch (IllegalArgumentException failure) {
            throw new IllegalStateException("PROTOTYPE_ACCESS_PASSWORD_HASH must be a PBKDF2-SHA256 verifier");
        }
    }

    record Verifier(byte[] salt, byte[] digest) {}

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String method = request.getMethod();
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");

        if ("/healthz".equals(path) && ("GET".equals(method) || "HEAD".equals(method))) {
            chain.doFilter(request, response);
            return;
        }

        String token = readToken(request);
        PrivateAccessSession session = token == null ? null : sessions.get(token);
        boolean authenticated = session != null && session.isActive();
        if (LOGIN.equals(path) && "GET".equals(method)) {
            if (authenticated) redirect(response, "/");
            else form(response, 200, "Sign in", LOGIN, true);
        } else if (LOGIN.equals(path) && "POST".equals(method)) {
            // Only accept a password from the form body.
            if (request.getQueryString() != null || request.getContentType() == null
                    || !request.getContentType().equalsIgnoreCase("application/x-www-form-urlencoded")) {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                return;
            }
            if (authenticated) {
                redirect(response, "/");
                return;
            }
            if (!admitLogin()) {
                response.setHeader(HttpHeaders.RETRY_AFTER, "15");
                form(response, 429, "Too many attempts. Try again shortly.", LOGIN, true);
                return;
            }
            String[] passwords = request.getParameterValues("password");
            String password = passwords != null && passwords.length == 1 ? passwords[0] : "";
            if (!passwordMatches(password)) {
                form(response, 401, "Password incorrect", LOGIN, true);
                return;
            }
            String newToken = openSession();
            if (newToken == null) {
                form(response, 503, "Sign-in capacity reached. Try again later.", LOGIN, true);
                return;
            }
            setCookie(response, newToken, sessionSeconds);
            redirect(response, "/");
        } else if (LOGOUT.equals(path) && "GET".equals(method) && authenticated) {
            form(response, 200, "Sign out", LOGOUT, false);
        } else if (LOGOUT.equals(path) && "POST".equals(method)) {
            if (authenticated) revoke(token, session);
            setCookie(response, "", 0);
            redirect(response, LOGIN);
        } else if (authenticated) {
            request.setAttribute(PrivateAccessSession.ATTRIBUTE, session);
            chain.doFilter(request, response);
        } else if ("GET".equals(method)
                && ("/".equals(path) || "/workspace".equals(path) || "/index.html".equals(path))) {
            redirect(response, LOGIN);
        } else {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        }
    }

    private synchronized boolean admitLogin() {
        long now = System.nanoTime();
        loginTokens = Math.min(LOGIN_BURST, loginTokens + (now - lastLoginCheck) / 15_000_000_000.0);
        lastLoginCheck = now;
        if (loginTokens < 1) return false;
        loginTokens--;
        return true;
    }

    private boolean passwordMatches(String password) {
        if (password.isEmpty() || password.length() > 256) return false;
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256);
        try {
            byte[] candidate = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            try {
                return MessageDigest.isEqual(passwordHash, candidate);
            } finally {
                Arrays.fill(candidate, (byte) 0);
            }
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Password verification unavailable");
        } finally {
            spec.clearPassword();
        }
    }

    private synchronized String openSession() {
        // Also bound scheduled expiry work, including sessions that signed out early.
        if (sessions.size() >= MAX_SESSIONS) return null;
        byte[] entropy = new byte[32];
        random.nextBytes(entropy);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        PrivateAccessSession session = new PrivateAccessSession(System.nanoTime() + TimeUnit.SECONDS.toNanos(sessionSeconds));
        sessions.put(token, session);
        expiryTasks.put(token, expiration.schedule(() -> revoke(token, session), sessionSeconds, TimeUnit.SECONDS));
        return token;
    }

    private void revoke(String token, PrivateAccessSession session) {
        synchronized (this) {
            if (!sessions.remove(token, session)) return;
            var task = expiryTasks.remove(token);
            if (task != null) task.cancel(false);
        }
        session.revoke();
    }

    @PreDestroy
    void stop() {
        expiration.shutdownNow();
    }

    private static String readToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        String token = null;
        for (Cookie cookie : cookies) {
            if (!COOKIE_NAME.equals(cookie.getName())) continue;
            if (token != null || !cookie.getValue().matches("[A-Za-z0-9_-]{43}")) return null;
            token = cookie.getValue();
        }
        return token;
    }

    private static void setCookie(HttpServletResponse response, String value, long seconds) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE_NAME, value)
                .secure(true).httpOnly(true).sameSite("Strict").path("/").maxAge(seconds).build().toString());
    }

    private static void redirect(HttpServletResponse response, String path) {
        response.setStatus(HttpServletResponse.SC_SEE_OTHER);
        response.setHeader(HttpHeaders.LOCATION, path);
    }

    private static void form(HttpServletResponse response, int status, String title, String action, boolean password)
            throws IOException {
        response.setStatus(status);
        response.setHeader("Content-Security-Policy",
                "default-src 'none'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'");
        response.setContentType("text/html");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String input = password
                ? "<label>Password <input name=\"password\" type=\"password\" autocomplete=\"current-password\" required maxlength=\"256\"></label>"
                : "";
        response.getWriter().write("""
                <!doctype html>
                <html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">
                <title>Voice AI Agent</title></head>
                <body><main><h1>%s</h1><form method="post" action="%s">%s<button>%s</button></form></main></body></html>
                """.formatted(title, action, input, password ? "Sign in" : "Sign out"));
    }
}
