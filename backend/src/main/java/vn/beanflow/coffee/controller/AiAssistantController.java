package vn.beanflow.coffee.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.service.AiAssistantService;
import vn.beanflow.coffee.service.CurrentUserService;
import java.util.List;

/** Trợ lý AI: chỉ đọc số liệu; lịch sử chat riêng từng tài khoản. */
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiAssistantController {
    private final AiAssistantService ai;
    private final CurrentUserService users;

    public record ChatRequest(@NotBlank @Size(max = 1000) String message) {}

    @GetMapping("/status")
    public AiAssistantService.Status status(Authentication auth) { return ai.status(auth.getName()); }

    @GetMapping("/history")
    public List<AiAssistantService.MessageView> history(Authentication auth) { return ai.history(auth.getName()); }

    @PostMapping("/chat")
    public AiAssistantService.ChatResult chat(@Valid @RequestBody ChatRequest request, Authentication auth) {
        return ai.chat(users.require(auth), request.message());
    }
}
