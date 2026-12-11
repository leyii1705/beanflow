package vn.beanflow.coffee.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

/** Lịch sử trò chuyện với Trợ lý AI, lưu riêng theo tài khoản. */
@Entity
@Table(name = "ai_chat_messages", indexes = @Index(name = "idx_ai_chat_user_time", columnList = "username,created_at"))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class AiChatMessage {
    public enum Sender { USER, ASSISTANT }
    public enum Status { OK, ERROR }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 50)
    private String username;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 12)
    private Sender sender;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 12)
    private Status status;
    @Column(nullable = false, columnDefinition = "text")
    private String content;
    @Column(nullable = false)
    private LocalDateTime createdAt;
}
