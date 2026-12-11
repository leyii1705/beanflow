package vn.beanflow.coffee.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.dto.ApiDtos.CartRequest;
import vn.beanflow.coffee.service.MainInternalQrService;

import java.security.Principal;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.CacheControl;

@RestController
@RequestMapping("/api/internal-qr")
public class InternalQrController {
    private final MainInternalQrService service;
    public InternalQrController(MainInternalQrService service) { this.service = service; }

    public record Create(@NotNull @Valid CartRequest cart, @NotBlank String idempotencyKey) {}

    @GetMapping("/availability")
    public java.util.Map<String, Boolean> availability() {
        try { service.requireAvailable(); return java.util.Map.of("enabled", true); }
        catch (RuntimeException unavailable) { return java.util.Map.of("enabled", false); }
    }

    @PostMapping("/requests")
    @PreAuthorize("hasAnyRole('MANAGER','CASHIER','SERVER')")
    public MainInternalQrService.Created create(@Valid @RequestBody Create request, Principal principal) {
        return service.create(request.cart(), request.idempotencyKey(), principal.getName());
    }

    @GetMapping(value = "/receipts/{orderId}", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasAnyRole('MANAGER','CASHIER','SERVER')")
    public ResponseEntity<byte[]> receipt(@PathVariable Long orderId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF).body(service.receipt(orderId));
    }

    /** Order-based staff actions: the payment token is never needed by the cashier UI. */
    @GetMapping("/orders/{orderId}")
    public MainInternalQrService.View orderView(@PathVariable Long orderId) { return service.viewByOrder(orderId); }

    @PostMapping("/orders/{orderId}/confirm")
    public MainInternalQrService.View orderConfirm(@PathVariable Long orderId) { return service.confirmByOrder(orderId); }

    @PostMapping("/orders/{orderId}/cancel")
    public MainInternalQrService.View orderCancel(@PathVariable Long orderId) { return service.cancelByOrder(orderId); }

    /** The bank QR image supplied by the owner, served unchanged and only to logged-in staff. */
    @GetMapping(value = "/bank-qr.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> bankQr() throws Exception {
        service.requireAvailable();
        try (var in = new org.springframework.core.io.ClassPathResource("bank-qr.png").getInputStream()) {
            return ResponseEntity.ok().cacheControl(CacheControl.noCache().cachePrivate()).contentType(MediaType.IMAGE_PNG).body(in.readAllBytes());
        }
    }
}
