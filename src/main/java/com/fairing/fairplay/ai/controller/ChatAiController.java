package com.fairing.fairplay.ai.controller;

import com.fairing.fairplay.ai.dto.ChatRequestDto;
import com.fairing.fairplay.ai.dto.ChatResponseDto;
import com.fairing.fairplay.ai.service.ChatAiService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class ChatAiController {

    private final ChatAiService chatAiService;

    // 시스템 프롬프트·제공자를 호출자가 정하는 LLM 직통 API라 관리자만 쓴다. 사용자 채팅은 WebSocket(/app/ai-chat.sendMessage)을 쓴다.
    @PostMapping("/chat")
    @PreAuthorize("hasAuthority('ADMIN')")
    public ResponseEntity<ChatResponseDto> chat(@RequestBody ChatRequestDto req) throws Exception {
        String result = chatAiService.chat(req);
        return ResponseEntity.ok(new ChatResponseDto(result));
    }
}
