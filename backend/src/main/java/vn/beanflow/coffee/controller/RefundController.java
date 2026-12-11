package vn.beanflow.coffee.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.service.RefundService;
import java.math.BigDecimal;
import java.security.Principal;

@RestController
@RequestMapping("/api/orders/{id}/refunds")
@PreAuthorize("hasRole('MANAGER')")
@RequiredArgsConstructor
public class RefundController {
 private final RefundService refunds;
 public record Request(@NotNull @DecimalMin("0.01") @Digits(integer=10,fraction=2) BigDecimal amount,
  @NotBlank @Size(max=80) String idempotencyKey,@NotBlank @Size(max=200) String reason,@AssertTrue boolean confirmed) {}
 @PostMapping
 public RefundService.Refund record(@PathVariable long id,@Valid @RequestBody Request request,Principal actor){
  return refunds.record(id,request.amount(),request.idempotencyKey(),request.reason(),actor.getName());
 }
}
