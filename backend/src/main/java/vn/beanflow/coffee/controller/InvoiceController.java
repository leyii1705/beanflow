package vn.beanflow.coffee.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.service.InvoicePdfService;
import java.io.IOException;

@RestController
@RequestMapping("/api/v1/invoices")
@RequiredArgsConstructor
public class InvoiceController {
    private final InvoicePdfService invoices;

    /** Printable receipt generated from saved paid-order data (not calculated by the frontend). */
    @GetMapping(value = "/{orderId}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasAnyRole('MANAGER','CASHIER','SERVER')")
    public ResponseEntity<byte[]> download(@PathVariable Long orderId) throws IOException {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=beanflow-invoice-" + orderId + ".pdf")
                .cacheControl(CacheControl.noStore())
                .body(invoices.generate(orderId));
    }
}
