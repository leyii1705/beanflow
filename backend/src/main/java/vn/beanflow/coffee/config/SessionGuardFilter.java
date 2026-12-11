package vn.beanflow.coffee.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.Set;

/**
 * Guards server-side sessions.
 * 1) CSRF: a state-changing request authenticated by the session cookie must carry the custom
 *    X-BeanFlow-Request header (a cross-site page cannot add it: CORS only allows our own origin)
 *    and, when the browser sends an Origin header, it must match this host.
 * 2) Revalidation: the session is dropped as soon as the employee is deactivated, the role changes
 *    or the password hash changes (password reset), so old sessions cannot outlive the credentials.
 */
public final class SessionGuardFilter extends OncePerRequestFilter {
    public static final String CSRF_HEADER = "X-BeanFlow-Request";
    private static final Set<String> SAFE = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private final UserDetailsService users;

    public SessionGuardFilter(UserDetailsService users) { this.users = users; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof UserDetails principal) {
            if (!stillValid(principal)) {
                SecurityContextHolder.clearContext();
                HttpSession session = request.getSession(false);
                if (session != null) session.invalidate();
            } else if (!SAFE.contains(request.getMethod()) && !sameOriginAjax(request)) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "CSRF");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private boolean stillValid(UserDetails principal) {
        try {
            UserDetails current = users.loadUserByUsername(principal.getUsername());
            return current.isEnabled() && current.getPassword().equals(principal.getPassword())
                    && current.getAuthorities().equals(principal.getAuthorities());
        } catch (RuntimeException gone) {
            return false;
        }
    }

    static boolean sameOriginAjax(HttpServletRequest request) {
        if (request.getHeader(CSRF_HEADER) == null) return false;
        String origin = request.getHeader("Origin");
        if (origin == null || origin.isBlank()) return true;
        try {
            URI uri = URI.create(origin);
            String host = request.getHeader("Host");
            String originHost = uri.getPort() < 0 ? uri.getHost() : uri.getHost() + ":" + uri.getPort();
            return host != null && host.equalsIgnoreCase(originHost);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
