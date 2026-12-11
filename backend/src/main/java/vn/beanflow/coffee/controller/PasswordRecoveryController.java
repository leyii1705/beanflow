package vn.beanflow.coffee.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.service.PasswordRecoveryService;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class PasswordRecoveryController {
    private final PasswordRecoveryService recovery;
    public PasswordRecoveryController(PasswordRecoveryService recovery) { this.recovery=recovery; }
    public record EmailRequest(String email) {}
    public record VerifyRequest(String email,String otp) {}
    public record ResetRequest(String token,String password,String confirmation) {}
    public record EnrollmentRequest(Long employeeId,String email,String otp) {}
    /** Lets the login page know (before the click) whether codes go to the local Mailpit inbox. */
    @org.springframework.web.bind.annotation.GetMapping("/password-recovery/mode")
    public Map<String,Object> mode() { return Map.of("localMailpit", recovery.isLocalMailpit()); }
    @PostMapping("/forgot-password")
    public Map<String,Object> forgot(@RequestBody EmailRequest request,HttpServletRequest http) {
        recovery.requestReset(request.email(),http.getRemoteAddr());
        return Map.of("message","Nếu email đủ điều kiện, mã xác nhận sẽ được gửi.","localMailpit",recovery.isLocalMailpit());
    }
    @PostMapping("/verify-reset-otp")
    public ResponseEntity<Map<String,String>> verify(@RequestBody VerifyRequest request,HttpServletRequest http) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("resetToken",recovery.verifyReset(request.email(),request.otp(),http.getRemoteAddr())));
    }
    @PostMapping("/reset-password")
    public Map<String,String> reset(@RequestBody ResetRequest request,HttpServletRequest http) {
        recovery.reset(request.token(),request.password(),request.confirmation(),http.getRemoteAddr());
        return Map.of("message","Mật khẩu đã được đặt lại.");
    }
    @PostMapping("/verified-email/request") @PreAuthorize("hasRole('MANAGER')")
    public Map<String,Object> enroll(@RequestBody EnrollmentRequest request,HttpServletRequest http) {
        if (request.employeeId()==null) throw new IllegalArgumentException("Thiếu nhân viên");
        recovery.beginEnrollment(request.employeeId(),request.email(),http.getRemoteAddr());
        return Map.of("message","Yêu cầu gửi mã xác minh đã được ghi nhận.","localMailpit",recovery.isLocalMailpit());
    }
    @PostMapping("/verified-email/confirm") @PreAuthorize("hasRole('MANAGER')")
    public Map<String,String> enrollConfirm(@RequestBody EnrollmentRequest request,HttpServletRequest http) {
        if (request.employeeId()==null) throw new IllegalArgumentException("Thiếu nhân viên");
        recovery.verifyEnrollment(request.employeeId(),request.email(),request.otp(),http.getRemoteAddr());
        return Map.of("message","Email đã được xác minh.");
    }
}
