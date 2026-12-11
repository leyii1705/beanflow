package vn.beanflow.coffee.config;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import java.nio.charset.StandardCharsets;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.*;
import vn.beanflow.coffee.repository.EmployeeRepository;
import java.util.List;

@Configuration
@org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {
    private final EmployeeRepository employeeRepository;

    @Value("${app.cors.allowed-origin}")
    private String allowedOrigin;

    /** true (mặc định): chỉ nhận request từ chính máy chủ quán. false: dùng khi deploy lên mạng (Render). */
    @Value("${app.security.loopback-only:true}")
    private boolean loopbackOnly;

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService() {
        return username -> employeeRepository.findByUsernameAndActiveTrue(username)
                .map(employee -> User.withUsername(employee.getUsername())
                        .password(employee.getPassword())
                        .roles(employee.getRole().name())
                        .build())
                .orElseThrow(() -> new UsernameNotFoundException("Tài khoản không tồn tại"));
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                // Allow only same-origin embedding of /operations.html into the BeanFlow dashboard.
                // Spring Security otherwise sends X-Frame-Options: DENY, causing a blocked iframe.
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin())
                        .contentSecurityPolicy(csp -> csp.policyDirectives("object-src 'none'; base-uri 'self'; frame-ancestors 'self'")))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/index.html", "/styles.css", "/app.js", "/favicon.svg", "/operations.html", "/operations.js", "/uploads/products/**", "/error").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/password-recovery/mode").permitAll()
                        // Phân quyền: bán hàng/thanh toán = MANAGER, CASHIER, SERVER; pha chế/xuất kho = MANAGER, BARISTA, SERVER;
                        // báo cáo doanh thu = MANAGER, CASHIER, SERVER. Nhập kho chỉ MANAGER (kiểm tra thêm ở InventoryController).
                        .requestMatchers(HttpMethod.POST, "/api/internal-qr/**").hasAnyRole("MANAGER", "CASHIER", "SERVER")
                        .requestMatchers(HttpMethod.GET, "/api/internal-qr/receipts/**").hasAnyRole("MANAGER", "CASHIER", "SERVER")
                        .requestMatchers("/api/v1/invoices/**").hasAnyRole("MANAGER", "CASHIER", "SERVER")
                        .requestMatchers("/api/reports/**", "/api/dashboard/**").hasAnyRole("MANAGER", "CASHIER", "SERVER")
                        .requestMatchers(HttpMethod.POST, "/api/inventory/transactions").hasAnyRole("MANAGER", "BARISTA", "SERVER")
                        .requestMatchers(HttpMethod.POST, "/api/inventory/ingredients").hasRole("MANAGER")
                        .requestMatchers(HttpMethod.PUT, "/api/inventory/ingredients/**").hasRole("MANAGER")
                        .requestMatchers(HttpMethod.DELETE, "/api/inventory/ingredients/**").hasRole("MANAGER")
                        .requestMatchers(HttpMethod.POST, "/api/auth/forgot-password", "/api/auth/verify-reset-otp", "/api/auth/reset-password").permitAll()
                        .requestMatchers("/api/internal-qr/**").hasAnyRole("MANAGER", "CASHIER", "BARISTA", "SERVER")
                        .requestMatchers(HttpMethod.GET, "/api/product-categories/**").authenticated()
                        .requestMatchers("/api/product-categories/**").hasRole("MANAGER")
                        .requestMatchers(HttpMethod.GET, "/api/v1/recipes/**").authenticated()
                        .requestMatchers("/api/v1/recipes/**").hasRole("MANAGER")
                        .requestMatchers(HttpMethod.GET, "/api/products/**").authenticated()
                        .requestMatchers("/api/products/**").hasRole("MANAGER")
                        .requestMatchers("/api/employees/**").hasRole("MANAGER")
                        .requestMatchers("/api/inventory/**").hasAnyRole("MANAGER", "CASHIER", "BARISTA", "SERVER")
                        .requestMatchers(HttpMethod.POST, "/api/orders/checkout", "/api/orders/validate").hasAnyRole("MANAGER", "CASHIER", "SERVER")
                        .requestMatchers(HttpMethod.POST, "/api/orders/*/refunds").hasRole("MANAGER")
                        .requestMatchers(HttpMethod.POST, "/api/orders/**").denyAll()
                        .requestMatchers(HttpMethod.DELETE, "/api/orders/**").denyAll()
                        .requestMatchers(HttpMethod.PATCH, "/api/orders/**").hasAnyRole("MANAGER", "BARISTA", "SERVER")
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())
                // Login is POST /api/auth/login: the password is sent once and a server-side session
                // (HttpOnly, SameSite=Lax cookie) is used afterwards. CSRF is enforced by SessionGuardFilter
                // (custom header + Origin check); no browser-native authentication popups.
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .addFilterBefore(new LoopbackOnlyFilter(loopbackOnly), AnonymousAuthenticationFilter.class)
                .addFilterBefore(new SessionGuardFilter(userDetailsService()),
                        AnonymousAuthenticationFilter.class)
                .exceptionHandling(ex -> ex.authenticationEntryPoint((request, response, exception) -> {
                    response.setStatus(HttpStatus.UNAUTHORIZED.value());
                    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.getWriter().write("{\"message\":\"Vui lòng đăng nhập BeanFlow để tiếp tục.\"}");
                }))
                .build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.of(allowedOrigin));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }
}
