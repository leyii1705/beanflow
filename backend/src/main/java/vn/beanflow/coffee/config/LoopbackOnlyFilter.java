package vn.beanflow.coffee.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.net.InetAddress;

/** BeanFlow is used on the shop computer only: requests from other machines are refused. */
public final class LoopbackOnlyFilter extends OncePerRequestFilter {
    private final boolean enforce;

    /** enforce=false chỉ dùng khi deploy lên mạng (LOOPBACK_ONLY=false); mặc định luôn chặn máy khác. */
    public LoopbackOnlyFilter(boolean enforce) { this.enforce = enforce; }

    public LoopbackOnlyFilter() { this(true); }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (!enforce) {
            chain.doFilter(request, response);
            return;
        }
        boolean loopback;
        try {
            loopback = InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress();
        } catch (Exception ignored) { loopback = false; }
        if (!loopback) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        chain.doFilter(request, response);
    }
}
