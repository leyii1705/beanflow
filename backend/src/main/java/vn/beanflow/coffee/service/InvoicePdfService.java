package vn.beanflow.coffee.service;

import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.model.CustomerOrder;
import vn.beanflow.coffee.repository.OrderRepository;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Sales receipt for a confirmed payment. Read solely from persisted order data. */
@Service
@RequiredArgsConstructor
public class InvoicePdfService {
    private final OrderRepository orders;

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final List<String> FONT_PATHS = List.of(
            "C:/Windows/Fonts/arial.ttf", "C:/Windows/Fonts/segoeui.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
            "/usr/share/fonts/truetype/liberation2/LiberationSans-Regular.ttf"
    );

    @Transactional(readOnly = true)
    public byte[] generate(Long id) throws IOException {
        CustomerOrder order = orders.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy đơn hàng: " + id));
        if (order.getPaidAt() == null || order.getPaymentMethod() == null) {
            throw new IllegalStateException("Chỉ được xuất hóa đơn sau khi thanh toán thành công.");
        }
        return render(order, order.getPaidAt(), false);
    }

    /** Only the internal QR service may call this after validating its confirmation record. */
    @Transactional(readOnly = true)
    public byte[] generateInternal(Long id, java.time.LocalDateTime confirmedAt) throws IOException {
        if (confirmedAt == null) throw new IllegalArgumentException("Chưa xác nhận nội bộ");
        CustomerOrder order = orders.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy đơn hàng: " + id));
        return render(order, confirmedAt, true);
    }

    private byte[] render(CustomerOrder order, java.time.LocalDateTime issuedAt, boolean internal) throws IOException {
        Path fontPath = FONT_PATHS.stream().map(Path::of).filter(Files::isRegularFile)
                .findFirst().orElseThrow(() -> new IllegalStateException(
                        "Không tìm thấy font Unicode trên máy chủ để xuất hóa đơn tiếng Việt."));
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDType0Font font;
            try (var fontInput = Files.newInputStream(fontPath)) {
                font = PDType0Font.load(document, fontInput, true);
            }
            // Receipt height scales with actual line count; single page unless an abnormally large order.
            float width = 320;
            float height = Math.max(450, 310 + order.getItems().size() * 44);
            PDPage page = new PDPage(new PDRectangle(width, height));
            document.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(document, page)) {
                float y = height - 36;
                y = line(cs, font, 15, 22, y, "BEANFLOW COFFEE");
                boolean simulated = order.getPaymentMethod() == CustomerOrder.PaymentMethod.VNPAY_SIMULATED;
                y = line(cs, font, 9, 22, y, simulated ? "HÓA ĐƠN THỬ NGHIỆM" : internal ? "PHIẾU THANH TOÁN – CHUYỂN KHOẢN QR" : "PHIẾU THANH TOÁN / SALES RECEIPT");
                y -= 12;
                y = line(cs, font, 10, 22, y, "Mã đơn: " + order.getCode());
                y = line(cs, font, 10, 22, y, (internal ? "Ngày xác nhận: " : "Ngày thanh toán: ") + issuedAt.format(DATE));
                y = line(cs, font, 10, 22, y, "Thu ngân: " + (order.getCashier() == null ? "Chưa ghi nhận" : order.getCashier().getFullName()));
                y = line(cs, font, 10, 22, y, "Hình thức: " + (order.getPaymentMethod() == CustomerOrder.PaymentMethod.CASH ? "Tiền mặt" : simulated ? "Thanh toán thử nghiệm" : "Thanh toán QR"));
                y -= 10;
                y = line(cs, font, 10, 22, y, "CHI TIẾT ĐƠN HÀNG");
                for (var item : order.getItems()) {
                    y = line(cs, font, 9, 22, y, truncate(item.displayLabel(), 43));
                    y = line(cs, font, 9, 34, y, item.getQuantity() + " x " + price(item.getUnitPrice()) + " = " +
                            price(item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()))));
                    y -= 5;
                }
                y -= 6;
                y = line(cs, font, 12, 22, y, "TỔNG THANH TOÁN: " + price(order.getTotal()));
                y -= 13;
                if (simulated) {
                    y = line(cs, font, 9, 22, y, "Đơn thử nghiệm cũ.");
                    y = line(cs, font, 9, 22, y, "Không có tiền thực thu.");
                } else if (internal) {
                    y = line(cs, font, 9, 22, y, "Chuyển khoản QR – nhân viên đã xác nhận");
                    y = line(cs, font, 9, 22, y, "nhận tiền vào tài khoản ngân hàng.");
                } else if (order.getPaymentMethod() == CustomerOrder.PaymentMethod.QR) {
                    y = line(cs, font, 9, 22, y, "Chứng từ thử nghiệm – Không xác nhận");
                    y = line(cs, font, 9, 22, y, "đã nhận tiền ngân hàng.");
                }
                y -= 10;
                line(cs, font, 9, 22, y, "Cảm ơn quý khách và hẹn gặp lại!");
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    private static String truncate(String text, int max) {
        if (text == null) return "";
        return text.length() > max ? text.substring(0, max - 1) + "…" : text;
    }
    private static String price(BigDecimal value) { return value.stripTrailingZeros().toPlainString() + " VND"; }
    private static float line(PDPageContentStream cs, PDType0Font font, int size, float x, float y, String text) throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(text);
        cs.endText();
        return y - (size + 8);
    }
}
