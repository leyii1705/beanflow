package vn.beanflow.coffee.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import vn.beanflow.coffee.model.AiChatMessage;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.repository.AiChatMessageRepository;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Trợ lý AI (Gemini). Bảo mật:
 * - API key chỉ ở backend (biến môi trường GEMINI_API_KEY), không gửi xuống trình duyệt.
 * - AI KHÔNG truy vấn DB và không chạy SQL: backend lấy số liệu qua StatsService (chỉ đọc, cùng nguồn với
 *   Dashboard/Báo cáo), lọc theo quyền của tài khoản rồi gửi kèm câu hỏi. AI không có công cụ ghi dữ liệu.
 * - Giới hạn lượt gọi theo phút/ngày, chỉ gửi vài lượt hội thoại gần nhất để tiết kiệm chi phí.
 */
@Service
@RequiredArgsConstructor
public class AiAssistantService {
    private final StatsService stats;
    private final AiChatMessageRepository messages;
    private final ObjectMapper objectMapper;

    @Value("${app.ai.gemini.api-key:}") private String apiKey;
    @Value("${app.ai.gemini.model:gemini-3.5-flash-lite}") private String model;
    @Value("${app.ai.gemini.base-url:https://generativelanguage.googleapis.com/v1beta}") private String baseUrl;
    @Value("${app.ai.rate-limit-per-minute:5}") private int perMinute;
    @Value("${app.ai.daily-limit:100}") private int perDay;
    @Value("${app.ai.history-turns:6}") private int historyTurns;
    @Value("${app.ai.max-output-tokens:1024}") private int maxOutputTokens;
    /** Gemini 3.x: mức suy nghĩ (minimal/low/medium/high). "low" = phản hồi nhanh; để trống để dùng mặc định của model. */
    @Value("${app.ai.thinking-level:low}") private String thinkingLevel;
    @Value("${app.ai.timeout-seconds:15}") private int timeoutSeconds;
    private volatile boolean thinkingSupported = true;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final Map<String, Deque<Long>> recentCalls = new ConcurrentHashMap<>();
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    public record MessageView(Long id, String sender, String status, String content, LocalDateTime createdAt) {
        static MessageView of(AiChatMessage m) {
            return new MessageView(m.getId(), m.getSender().name(), m.getStatus().name(), m.getContent(), m.getCreatedAt());
        }
    }
    public record ChatResult(MessageView question, MessageView answer, long remainingToday) {}
    /** connection: OK | ERROR | NOT_CONFIGURED – kết quả kiểm tra thật với Gemini (cache ngắn), không phải trạng thái giả. */
    public record Status(boolean configured, String model, int perMinute, long remainingToday,
                         String connection, String connectionMessage, LocalDateTime checkedAt, LocalDateTime serverStartedAt) {}

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AiAssistantService.class);
    private static final Duration CHECK_TTL = Duration.ofMinutes(5);
    private final LocalDateTime serverStartedAt = LocalDateTime.now(StatsService.ZONE).withNano(0);
    private volatile String connection = "UNCHECKED";
    private volatile String connectionMessage = null;
    private volatile LocalDateTime checkedAt = null;

    /** Chuẩn hóa giá trị đọc từ .env/biến môi trường (khoảng trắng, dấu nháy, ký tự CR). Không ghi log key. */
    static String clean(String v) {
        if (v == null) return "";
        String t = v.replace("\r", "").replace("\uFEFF", "").trim();
        if (t.length() >= 2 && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'"))))
            t = t.substring(1, t.length() - 1).trim();
        return t;
    }

    @jakarta.annotation.PostConstruct
    void init() {
        apiKey = clean(apiKey);
        model = clean(model).isEmpty() ? "gemini-3.5-flash-lite" : clean(model);
        if (configured()) log.info("Tro ly AI: GEMINI_API_KEY da nap (do dai {} ky tu), model={}", apiKey.length(), model);
        else log.warn("Tro ly AI: THIEU GEMINI_API_KEY (.env hoac bien moi truong). /api/ai/status se bao NOT_CONFIGURED.");
    }

    private static final String SYSTEM = """
            Bạn là "Trợ lý AI BeanFlow" cho quán cà phê, trả lời bằng tiếng Việt, ngắn gọn, rõ ràng, có số liệu cụ thể.
            QUY TẮC BẮT BUỘC:
            1. Chỉ dùng số liệu trong khối DỮ_LIỆU (JSON) của tin nhắn hiện tại. Tuyệt đối không bịa, không ước đoán số liệu.
               Nếu câu hỏi cần dữ liệu không có trong DỮ_LIỆU (ví dụ khoảng thời gian khác, trường null, "costComplete": false,
               hoặc khóa bị ẩn do phân quyền), hãy nói rõ là chưa có/không đủ dữ liệu hoặc tài khoản không có quyền xem.
            2. Doanh thu chỉ gồm đơn đã thanh toán thành công (đã có trong DỮ_LIỆU). "orderCount" là số đơn,
               "itemsSold" là tổng số ly/món bán ra – không được nhầm hai số này.
               Khi hỏi doanh thu, dùng "recorded"."amount" (tiền mặt + QR đã xác nhận, giống Bảng điều khiển); "current" chỉ gồm đơn tiền mặt.
            3. Kho có hai loại: "storage" = kho lưu trữ, "bar" = khu pha chế. Nguyên liệu chỉ trừ ở khu pha chế khi đơn Hoàn thành.
               Khi khu pha chế thấp, đề xuất XUẤT thêm từ kho lưu trữ; khi kho lưu trữ thấp, đề xuất NHẬP thêm.
            4. Bạn chỉ có quyền đọc. Không hứa hẹn hay hướng dẫn rằng bạn sẽ tự thêm/sửa/xóa dữ liệu, tạo đơn, nhập/xuất kho.
            5. Định dạng tiền: 1.250.000₫. Có thể dùng gạch đầu dòng. Đề xuất vận hành phải dựa trên số liệu đã nêu.
            """;

    public Status status(String username) {
        if (!configured()) { connection = "NOT_CONFIGURED"; connectionMessage = "Máy chủ chưa nạp GEMINI_API_KEY. Hãy cấu hình biến GEMINI_API_KEY (file .env khi chạy máy cá nhân, hoặc mục Environment khi chạy trên Render) rồi khởi động lại."; }
        else if (checkedAt == null || checkedAt.isBefore(LocalDateTime.now(StatsService.ZONE).minus(CHECK_TTL))) verifyConnection();
        return new Status(configured(), model, perMinute, remaining(username), connection, connectionMessage, checkedAt, serverStartedAt);
    }

    /** Gọi GET /models/{model} (không tốn token) để xác minh key + model thật sự dùng được. */
    private void verifyConnection() {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/models/" + URLEncoder.encode(model, StandardCharsets.UTF_8)))
                    .timeout(Duration.ofSeconds(10)).header("x-goog-api-key", apiKey).GET().build();
            int code = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (code < 300) markConnection("OK", null);
            else if (code == 404) markConnection("ERROR", "Không tìm thấy model \"" + model + "\". Kiểm tra GEMINI_MODEL.");
            else if (code == 400 || code == 401 || code == 403) markConnection("ERROR", "Gemini từ chối GEMINI_API_KEY (HTTP " + code + ").");
            else if (code == 429) markConnection("OK", "Gemini đang giới hạn lượt gọi, thử lại sau.");
            else markConnection("ERROR", "Gemini API lỗi (HTTP " + code + ").");
        } catch (Exception e) {
            markConnection("ERROR", "Máy chủ không kết nối được Gemini API (mạng/proxy).");
        }
    }

    private void markConnection(String state, String message) {
        connection = state; connectionMessage = message; checkedAt = LocalDateTime.now(StatsService.ZONE).withNano(0);
    }

    public List<MessageView> history(String username) {
        List<AiChatMessage> list = new ArrayList<>(messages.findTop50ByUsernameOrderByCreatedAtDesc(username));
        Collections.reverse(list);
        return list.stream().map(MessageView::of).toList();
    }

    public ChatResult chat(Employee user, String rawQuestion) {
        String question = rawQuestion == null ? "" : rawQuestion.trim();
        if (question.isEmpty()) throw new IllegalArgumentException("Vui lòng nhập câu hỏi.");
        if (question.length() > 1000) throw new IllegalArgumentException("Câu hỏi tối đa 1000 ký tự.");
        String username = user.getUsername();
        if (!inFlight.add(username))
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Trợ lý đang xử lý câu hỏi trước, vui lòng chờ.");
        try {
            checkRateLimit(username);
            List<AiChatMessage> previous = new ArrayList<>(messages.findTop6ByUsernameAndStatusOrderByCreatedAtDesc(username, AiChatMessage.Status.OK));
            Collections.reverse(previous);
            AiChatMessage q = messages.save(message(username, AiChatMessage.Sender.USER, AiChatMessage.Status.OK, question));
            AiChatMessage answer;
            String direct = directAnswer(question, new StatsService.Viewer(user.getRole()));
            if (direct != null) {
                // Câu hỏi thống kê đơn giản: trả lời trực tiếp từ StatsService (cùng nguồn Dashboard/Báo cáo), không gọi Gemini.
                answer = message(username, AiChatMessage.Sender.ASSISTANT, AiChatMessage.Status.OK, direct);
            } else if (!configured()) {
                answer = message(username, AiChatMessage.Sender.ASSISTANT, AiChatMessage.Status.ERROR,
                        "Trợ lý AI chưa được cấu hình: máy chủ không nạp được GEMINI_API_KEY. Hãy cấu hình biến GEMINI_API_KEY (file .env khi chạy máy cá nhân, hoặc mục Environment trên Render) rồi khởi động lại.");
            } else {
                String reply;
                AiChatMessage.Status st = AiChatMessage.Status.OK;
                try {
                    String data = objectMapper.writeValueAsString(buildContext(question, new StatsService.Viewer(user.getRole())));
                    reply = callGemini(previous.subList(Math.max(0, previous.size() - historyTurns), previous.size()), question, data, user.getRole());
                    markConnection("OK", null);
                } catch (AiException e) {
                    reply = e.getMessage();
                    st = AiChatMessage.Status.ERROR;
                    // Hết thời gian chờ / 429 / quá tải là lỗi tạm thời, không phải lỗi cấu hình kết nối.
                    String m = e.getMessage();
                    if (m.startsWith("[Lỗi xác thực") || m.startsWith("[Lỗi yêu cầu") || m.startsWith("[Lỗi mạng") || m.startsWith("Không tìm thấy model"))
                        markConnection("ERROR", m);
                } catch (Exception e) {
                    log.warn("Tro ly AI loi xu ly: {}", e.getClass().getSimpleName());
                    markConnection("ERROR", "Lỗi nội bộ khi xử lý câu hỏi.");
                    reply = "Không thể xử lý câu hỏi lúc này. Vui lòng thử lại sau.";
                    st = AiChatMessage.Status.ERROR;
                }
                answer = message(username, AiChatMessage.Sender.ASSISTANT, st, reply);
            }
            answer = messages.save(answer);
            // Câu hỏi lỗi không đưa vào ngữ cảnh lần sau.
            if (answer.getStatus() == AiChatMessage.Status.ERROR) { q.setStatus(AiChatMessage.Status.ERROR); messages.save(q); }
            return new ChatResult(MessageView.of(q), MessageView.of(answer), remaining(username));
        } finally {
            inFlight.remove(username);
        }
    }

    private boolean configured() { return apiKey != null && !apiKey.isBlank(); }

    private long remaining(String username) {
        LocalDateTime start = StatsService.today().atStartOfDay();
        return Math.max(0, perDay - messages.countByUsernameAndSenderAndCreatedAtAfter(username, AiChatMessage.Sender.USER, start));
    }

    private void checkRateLimit(String username) {
        if (remaining(username) <= 0)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Đã hết " + perDay + " lượt hỏi trong ngày. Vui lòng thử lại vào ngày mai.");
        long now = System.currentTimeMillis();
        Deque<Long> calls = recentCalls.computeIfAbsent(username, k -> new ArrayDeque<>());
        synchronized (calls) {
            while (!calls.isEmpty() && now - calls.peekFirst() > 60_000) calls.pollFirst();
            if (calls.size() >= perMinute)
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Bạn hỏi quá nhanh (tối đa " + perMinute + " câu/phút). Vui lòng chờ giây lát.");
            calls.addLast(now);
        }
    }

    private static AiChatMessage message(String user, AiChatMessage.Sender sender, AiChatMessage.Status status, String content) {
        return AiChatMessage.builder().username(user).sender(sender).status(status).content(content)
                .createdAt(LocalDateTime.now(StatsService.ZONE)).build();
    }

    private static final Pattern DATE = Pattern.compile("(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{4}))?");
    private static final Pattern MONTH = Pattern.compile("tháng\\s*(\\d{1,2})(?:\\s*[/-]\\s*|\\s+năm\\s+)(\\d{4})");

    private static final List<String> ANALYTIC = List.of("so sánh", "so voi", "so với", "tại sao", "vì sao", "phân tích", "đề xuất",
            "gợi ý", "xu hướng", "dự báo", "lợi nhuận", "chi phí", "bán chạy", "bán chậm", "size", "nguyên liệu", "kho", "nên");

    /** Trả lời ngay câu hỏi thống kê đơn giản (doanh thu / số đơn / số món theo kỳ). Null nếu cần Gemini phân tích. */
    String directAnswer(String question, StatsService.Viewer viewer) {
        String q = question.toLowerCase(Locale.ROOT).trim();
        if (!viewer.canSeeRevenue() && List.of("doanh thu", "doanh số", "doanh so", "lợi nhuận", "loi nhuan", "chi phí", "chi phi", "giá vốn", "gia von").stream().anyMatch(q::contains))
            return "Tài khoản của bạn không có quyền xem doanh thu, chi phí hoặc lợi nhuận.";
        if (q.length() <= 100 && !DATE.matcher(q).find() && !MONTH.matcher(q).find()
                && !List.of("tại sao", "vì sao", "phân tích", "dự báo", "đề xuất", "gợi ý", "nên").stream().anyMatch(q::contains)) {
            if ((q.contains("nguyên liệu") || q.contains("tồn kho")) && (q.contains("sắp hết") || q.contains("tồn kho"))) {
                if (!viewer.canSeeStock()) return "Tài khoản không có quyền xem tồn kho.";
                boolean bar = q.contains("pha chế");
                boolean low = q.contains("sắp hết");
                var items = stats.stock().stream().filter(i -> !low || (bar ? i.barLow() : i.storageLow())).limit(30).toList();
                if (items.isEmpty()) return "Không có nguyên liệu phù hợp với yêu cầu.";
                return (bar ? "Tồn khu pha chế" : "Tồn kho lưu trữ") + ":\n" + items.stream()
                        .map(i -> "- " + i.name() + ": " + (bar ? i.bar() : i.storage()) + " " + i.unit())
                        .collect(java.util.stream.Collectors.joining("\n"));
            }
            if (q.contains("doanh thu") && q.contains("hôm nay") && q.contains("hôm qua")) {
                var s = stats.summary(StatsService.Period.DAY, StatsService.today(), viewer);
                return "Doanh thu hôm nay: " + money(recordedRevenue(s)) + "; hôm qua: " + money(previousRecordedRevenue(s)) + " (gồm tiền mặt và QR đã xác nhận, giống Bảng điều khiển).";
            }
            if (q.contains("món") && (q.contains("bán chạy") || q.contains("bán chậm"))) {
                var period = q.contains("tuần") ? StatsService.Period.WEEK : q.contains("tháng") ? StatsService.Period.MONTH : StatsService.Period.DAY;
                var s = stats.summary(period, StatsService.today(), viewer);
                var list = q.contains("bán chậm") ? s.slowProducts() : s.topProducts();
                if (list.isEmpty()) return s.label() + ": chưa có dữ liệu món phù hợp.";
                return s.label() + " (đơn thực thu):\n" + list.stream().limit(5)
                        .map(p -> "- " + p.productName() + ": " + p.quantity() + " món")
                        .collect(java.util.stream.Collectors.joining("\n"));
            }
        }
        if (q.length() > 90 || ANALYTIC.stream().anyMatch(q::contains) || DATE.matcher(q).find() || MONTH.matcher(q).find()) return null;
        boolean revenue = q.contains("doanh thu") || q.contains("doanh số");
        boolean orders = q.contains("bao nhiêu đơn") || q.contains("số đơn");
        boolean items = q.contains("số món") || q.contains("bao nhiêu món") || q.contains("bao nhiêu ly") || q.contains("số ly");
        if (!revenue && !orders && !items) return null;
        if (!viewer.canSeeRevenue()) return "Tài khoản của bạn không có quyền xem doanh thu và thống kê bán hàng.";
        LocalDate today = StatsService.today();
        StatsService.Period period = StatsService.Period.DAY;
        LocalDate date = today;
        if (q.contains("hôm qua")) date = today.minusDays(1);
        else if (q.contains("tuần trước")) { period = StatsService.Period.WEEK; date = today.minusWeeks(1); }
        else if (q.contains("tuần")) period = StatsService.Period.WEEK;
        else if (q.contains("tháng trước")) { period = StatsService.Period.MONTH; date = today.minusMonths(1); }
        else if (q.contains("tháng")) period = StatsService.Period.MONTH;
        else if (q.contains("năm")) return null;
        StatsService.Summary s = stats.summary(period, date, viewer);
        StatsService.Totals t = s.current();
        long orderCount = s.recorded() == null ? t.orderCount() : s.recorded().orderCount();
        long itemsSold = s.recorded() == null ? t.itemsSold() : s.recorded().itemsSold();
        return s.label() + ":\n- Doanh thu: " + money(recordedRevenue(s)) + "\n- Số đơn đã thanh toán: " + orderCount
                + "\n- Số món/ly bán ra: " + itemsSold
                + "\n(Số liệu trực tiếp từ PostgreSQL, cùng nguồn với Dashboard/Báo cáo; chỉ tính đơn đã thanh toán thành công.)";
    }

    /** Doanh thu ghi nhận = tiền mặt + QR đã xác nhận nội bộ (cùng số với Bảng điều khiển). */
    private static java.math.BigDecimal recordedRevenue(StatsService.Summary s) {
        return s.recorded() != null ? s.recorded().amount() : s.current().revenue();
    }
    private static java.math.BigDecimal previousRecordedRevenue(StatsService.Summary s) {
        return s.previousRecorded() != null ? s.previousRecorded().amount() : s.previous().revenue();
    }

    private static String money(java.math.BigDecimal v) {
        java.text.DecimalFormatSymbols sym = new java.text.DecimalFormatSymbols(Locale.ROOT);
        sym.setGroupingSeparator('.');
        return new java.text.DecimalFormat("#,##0", sym).format(v == null ? java.math.BigDecimal.ZERO : v) + "₫";
    }

    /** Dữ liệu gửi kèm câu hỏi – chỉ từ StatsService (cùng quy tắc với Dashboard/Báo cáo), đã lọc quyền. */
    Map<String, Object> buildContext(String question, StatsService.Viewer viewer) {
        String q = question.toLowerCase(Locale.ROOT);
        LocalDate today = StatsService.today();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("now", LocalDateTime.now(StatsService.ZONE).withNano(0).toString());
        data.put("timezone", "Asia/Ho_Chi_Minh");
        data.put("viewerRole", viewer.role().name());
        if (!viewer.canSeeRevenue()) {
            data.put("thongKe", "Tài khoản không có quyền xem doanh thu, chi phí, lợi nhuận hoặc báo cáo; không được suy đoán hay tiết lộ các số liệu này.");
            data.put("tonKho", stockContext(q, viewer));
            return data;
        }
        Map<String, Object> periods = new LinkedHashMap<>();
        // Chỉ gửi chi tiết của kỳ được hỏi; kỳ khác chỉ gửi tổng → context nhỏ, Gemini trả lời nhanh hơn.
        boolean week = q.contains("tuần") || q.contains("tuan"), month = q.contains("tháng") || q.contains("thang");
        boolean dayDetail = !week && !month || q.contains("hôm nay") || q.contains("hom nay");
        StatsService.Summary sDay = stats.summary(StatsService.Period.DAY, today, viewer);
        StatsService.Summary sWeek = stats.summary(StatsService.Period.WEEK, today, viewer);
        StatsService.Summary sMonth = stats.summary(StatsService.Period.MONTH, today, viewer);
        periods.put("homNay", dayDetail ? compact(sDay) : totalsOnly(sDay));
        periods.put("tuanNay", week ? compact(sWeek) : totalsOnly(sWeek));
        periods.put("thangNay", month ? compact(sMonth) : totalsOnly(sMonth));
        if (q.contains("hôm qua") || q.contains("hom qua")) periods.put("homQua", compact(stats.summary(StatsService.Period.DAY, today.minusDays(1), viewer)));
        if (q.contains("tuần trước") || q.contains("tuan truoc")) periods.put("tuanTruoc", compact(stats.summary(StatsService.Period.WEEK, today.minusWeeks(1), viewer)));
        if (q.contains("tháng trước") || q.contains("thang truoc")) periods.put("thangTruoc", compact(stats.summary(StatsService.Period.MONTH, today.minusMonths(1), viewer)));
        Matcher m = MONTH.matcher(q);
        if (m.find()) {
            try { LocalDate d = LocalDate.of(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)), 1);
                  if (!d.isAfter(today)) periods.put("thang_" + m.group(1) + "_" + m.group(2), compact(stats.summary(StatsService.Period.MONTH, d, viewer)));
            } catch (DateTimeException ignored) { }
        } else {
            Matcher d = DATE.matcher(q);
            int added = 0;
            while (d.find() && added < 3) {
                try {
                    int year = d.group(3) == null ? today.getYear() : Integer.parseInt(d.group(3));
                    LocalDate day = LocalDate.of(year, Integer.parseInt(d.group(2)), Integer.parseInt(d.group(1)));
                    if (!day.isAfter(today)) { periods.put("ngay_" + day, compact(stats.summary(StatsService.Period.DAY, day, viewer))); added++; }
                } catch (DateTimeException ignored) { }
            }
        }
        data.put("thongKe", periods);
        data.put("tonKho", stockContext(q, viewer));
        return data;
    }

    private Object stockContext(String q, StatsService.Viewer viewer) {
        boolean stockQuestion = List.of("kho", "nguyên liệu", "nguyen lieu", "hết", "tồn", "pha chế", "nhập", "xuất").stream().anyMatch(q::contains);
        if (!stockQuestion) return "Không gửi kèm vì câu hỏi không liên quan tồn kho";
        return viewer.canSeeStock() ? stats.stock() : "Tài khoản không có quyền xem tồn kho";
    }

    private static Map<String, Object> totalsOnly(StatsService.Summary s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", s.label());
        m.put("current", s.current());
        m.put("recorded", s.recorded());
        m.put("previous", Map.of("label", s.previousLabel(), "totals", s.previous()));
        m.put("previousRecorded", s.previousRecorded());
        return m;
    }

    private static Map<String, Object> compact(StatsService.Summary s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", s.label());
        m.put("current", s.current());
        m.put("recorded", s.recorded());
        m.put("previous", Map.of("label", s.previousLabel(), "totals", s.previous()));
        m.put("previousRecorded", s.previousRecorded());
        m.put("cost", s.cost());
        m.put("profit", s.profit());
        m.put("costComplete", s.costComplete());
        if (s.costNote() != null) m.put("costNote", s.costNote());
        m.put("series", s.series().stream().filter(p -> p.orders() > 0).toList());
        m.put("topProducts", s.topProducts().stream().limit(5).toList());
        m.put("slowProducts", s.slowProducts());
        m.put("sizes", s.sizes());
        m.put("stockMovements", s.stockMovements());
        m.put("ingredientUsage", s.ingredientUsage().stream().limit(15).toList());
        return m;
    }

    static class AiException extends RuntimeException { AiException(String m) { super(m); } }

    private String callGemini(List<AiChatMessage> history, String question, String dataJson, Employee.Role role) throws Exception {
        return callGemini(history, question, dataJson, role, 0);
    }

    /** attempt: số lần đã thử lại khi Gemini báo 500/503 (quá tải tạm thời). */
    private String callGemini(List<AiChatMessage> history, String question, String dataJson, Employee.Role role, int attempt) throws Exception {
        ObjectNode body = objectMapper.createObjectNode();
        body.putObject("systemInstruction").putArray("parts").addObject().put("text", SYSTEM);
        ArrayNode contents = body.putArray("contents");
        for (AiChatMessage h : history) {
            ObjectNode c = contents.addObject();
            c.put("role", h.getSender() == AiChatMessage.Sender.USER ? "user" : "model");
            String t = h.getContent();
            c.putArray("parts").addObject().put("text", t.length() > 600 ? t.substring(0, 600) + "…" : t);
        }
        // Gemini yêu cầu lượt đầu là user và xen kẽ; bỏ lượt model mở đầu nếu có.
        while (contents.size() > 0 && "model".equals(contents.get(0).path("role").asText())) contents.remove(0);
        ObjectNode current = contents.addObject();
        current.put("role", "user");
        current.putArray("parts").addObject().put("text",
                "DỮ_LIỆU (JSON, vai trò người hỏi: " + role + "):\n" + dataJson + "\n\nCÂU HỎI: " + question);
        ObjectNode config = body.putObject("generationConfig");
        config.put("temperature", 0.2);
        config.put("maxOutputTokens", maxOutputTokens);
        boolean useThinking = thinkingSupported && model.startsWith("gemini-3") && thinkingLevel != null && !thinkingLevel.isBlank();
        if (useThinking) config.putObject("thinkingConfig").put("thinkingLevel", thinkingLevel.trim().toLowerCase(Locale.ROOT));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/models/" + URLEncoder.encode(model, StandardCharsets.UTF_8) + ":generateContent"))
                .timeout(Duration.ofSeconds(Math.max(10, timeoutSeconds)))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (java.net.http.HttpTimeoutException e) {
            throw new AiException("[Hết thời gian chờ] Gemini không phản hồi trong " + Math.max(10, timeoutSeconds)
                    + " giây (model " + model + "). Hãy hỏi ngắn gọn hơn hoặc thử lại sau.");
        } catch (java.io.IOException e) {
            throw new AiException("[Lỗi mạng] Không kết nối được tới Gemini API. Kiểm tra Internet/proxy của máy chủ.");
        }
        int code = response.statusCode();
        // Model không nhận thinkingConfig: tắt tham số này và gửi lại đúng 1 lần (không retry vòng lặp).
        if (code == 400 && useThinking && response.body() != null && response.body().toLowerCase(Locale.ROOT).contains("thinking")) {
            thinkingSupported = false;
            log.warn("Tro ly AI: model {} khong ho tro thinkingLevel, tat tham so nay.", model);
            return callGemini(history, question, dataJson, role, attempt);
        }
        // 500/503 thường chỉ là quá tải tạm thời: chờ ngắn rồi thử lại tối đa 2 lần trước khi báo lỗi.
        if ((code == 500 || code == 503) && attempt < 2) {
            log.warn("Tro ly AI: Gemini tra ve {}, thu lai lan {}.", code, attempt + 1);
            Thread.sleep(1500L * (attempt + 1));
            return callGemini(history, question, dataJson, role, attempt + 1);
        }
        if (code == 429) throw new AiException("[Giới hạn 429] Gemini API đang giới hạn lượt gọi hoặc hết hạn mức. Vui lòng thử lại sau ít phút.");
        if (code == 500 || code == 503) throw new AiException("[Gemini quá tải " + code + "] Máy chủ Gemini đang bận. Vui lòng thử lại sau.");
        if (code == 401 || code == 403) throw new AiException("[Lỗi xác thực " + code + "] Gemini từ chối GEMINI_API_KEY. Kiểm tra key trong .env.");
        if (code == 400) throw new AiException("[Lỗi yêu cầu 400] Gemini không chấp nhận yêu cầu. Kiểm tra GEMINI_MODEL.");
        if (code == 404) throw new AiException("Không tìm thấy model \"" + model + "\". Kiểm tra biến GEMINI_MODEL.");
        if (code >= 300) throw new AiException("[Lỗi API " + code + "] Gemini API lỗi. Vui lòng thử lại sau.");
        JsonNode root = objectMapper.readTree(response.body());
        StringBuilder text = new StringBuilder();
        for (JsonNode part : root.path("candidates").path(0).path("content").path("parts")) {
            if (!part.path("thought").asBoolean(false)) text.append(part.path("text").asText(""));
        }
        if (text.toString().isBlank()) {
            String reason = root.path("promptFeedback").path("blockReason").asText(root.path("candidates").path(0).path("finishReason").asText(""));
            throw new AiException("Gemini không trả về nội dung" + (reason.isBlank() ? "." : " (" + reason + ")."));
        }
        return text.toString().trim();
    }
}
