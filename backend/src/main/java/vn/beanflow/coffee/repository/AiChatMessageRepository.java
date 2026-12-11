package vn.beanflow.coffee.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vn.beanflow.coffee.model.AiChatMessage;
import java.time.LocalDateTime;
import java.util.List;

public interface AiChatMessageRepository extends JpaRepository<AiChatMessage, Long> {
    List<AiChatMessage> findTop50ByUsernameOrderByCreatedAtDesc(String username);
    List<AiChatMessage> findTop6ByUsernameAndStatusOrderByCreatedAtDesc(String username, AiChatMessage.Status status);
    long countByUsernameAndSenderAndCreatedAtAfter(String username, AiChatMessage.Sender sender, LocalDateTime after);
}
