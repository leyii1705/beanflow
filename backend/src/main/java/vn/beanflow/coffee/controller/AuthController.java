package vn.beanflow.coffee.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import vn.beanflow.coffee.dto.ApiDtos.LoginResponse;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.repository.EmployeeRepository;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {
    private static final int MAX_FAILURES = 5;
    private static final long LOCK_MILLIS = Duration.ofMinutes(5).toMillis();
    private final EmployeeRepository repository;
    private final UserDetailsService users;
    private final PasswordEncoder passwords;
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();
    private final ConcurrentHashMap<String, long[]> failures = new ConcurrentHashMap<>(); // {count, lastMillis}

    public record LoginRequest(String username, String password) {}

    @PostMapping("/login")
    public LoginResponse login(@RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        String username = body == null || body.username() == null ? "" : body.username().trim();
        String password = body == null || body.password() == null ? "" : body.password();
        String key = username.toLowerCase() + "|" + request.getRemoteAddr();
        long[] state = failures.get(key);
        long now = System.currentTimeMillis();
        if (state != null && state[0] >= MAX_FAILURES && now - state[1] < LOCK_MILLIS) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Đăng nhập sai quá nhiều lần. Vui lòng thử lại sau 5 phút.");
        }
        UserDetails user = null;
        try { user = users.loadUserByUsername(username); } catch (RuntimeException ignored) { }
        // Always run a BCrypt comparison so unknown users and wrong passwords look the same.
        boolean ok = user != null && user.isEnabled() && !password.isEmpty() && passwords.matches(password, user.getPassword());
        if (!ok) {
            failures.merge(key, new long[]{1, now}, (old, fresh) -> new long[]{now - old[1] >= LOCK_MILLIS ? 1 : old[0] + 1, now});
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Đăng nhập không thành công. Kiểm tra tài khoản và mật khẩu.");
        }
        failures.remove(key);
        if (request.getSession(false) != null) request.changeSessionId(); // prevent session fixation
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
        SecurityContextHolder.setContext(context);
        request.getSession(true);
        contexts.saveContext(context, request, response);
        Employee employee = repository.findByUsernameAndActiveTrue(user.getUsername()).orElseThrow();
        return new LoginResponse(employee.getId(), employee.getFullName(), employee.getUsername(), employee.getRole());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
    }

    @GetMapping("/me")
    public LoginResponse me(Authentication authentication) {
        Employee employee = repository.findByUsernameAndActiveTrue(authentication.getName()).orElseThrow();
        return new LoginResponse(employee.getId(), employee.getFullName(), employee.getUsername(), employee.getRole());
    }
}
