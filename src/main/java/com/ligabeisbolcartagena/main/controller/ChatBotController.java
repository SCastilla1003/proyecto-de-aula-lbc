package com.ligabeisbolcartagena.main.controller;

import com.ligabeisbolcartagena.main.service.ChatBotService;
import com.ligabeisbolcartagena.main.service.ChatBotService.ChatMessage;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Endpoint REST del ChatBot de la Liga de Béisbol de Cartagena.
 * Requiere autenticación (configurado en SecurityConfig).
 * Acepta POST con JSON: { message: "...", history: [{role, content}] }
 */
@RestController
@RequestMapping("/api/chatbot")
public class ChatBotController {

    private final ChatBotService chatBotService;

    public ChatBotController(ChatBotService chatBotService) {
        this.chatBotService = chatBotService;
    }

    @PostMapping("/mensaje")
    public ResponseEntity<Map<String, String>> mensaje(
            @RequestBody ChatRequest request) {

        if (request.message() == null || request.message().isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "El mensaje no puede estar vacío."));
        }

        List<ChatMessage> historial = request.history() != null
                ? request.history().stream()
                    .map(h -> new ChatMessage(h.role(), h.content()))
                    .toList()
                : List.of();

        boolean esAdmin = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));

        String respuesta = chatBotService.responder(request.message(), historial, esAdmin);
        return ResponseEntity.ok(Map.of("response", respuesta));
    }

    // Records para deserialización del JSON
    public record ChatRequest(String message, List<HistoryItem> history) {}
    public record HistoryItem(String role, String content) {}
}
