package com.fairing.fairplay.chat.websocket;

import com.fairing.fairplay.chat.entity.ChatRoom;
import com.fairing.fairplay.chat.repository.ChatRoomRepository;
import com.fairing.fairplay.chat.service.ChatRoomAccessService;
import com.fairing.fairplay.core.service.SessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.EnumSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
@RequiredArgsConstructor
public class SessionStompChannelInterceptor implements ChannelInterceptor {

    private static final Set<StompCommand> CLIENT_COMMANDS = EnumSet.of(
            StompCommand.CONNECT, StompCommand.STOMP, StompCommand.DISCONNECT,
            StompCommand.SEND, StompCommand.SUBSCRIBE, StompCommand.UNSUBSCRIBE,
            StompCommand.ACK, StompCommand.NACK,
            StompCommand.BEGIN, StompCommand.COMMIT, StompCommand.ABORT);

    private static final Set<String> SHARED_SUBSCRIPTIONS = Set.of(
            "/topic/chat-room-list",
            "/topic/notifications/broadcast",
            "/user/topic/notifications",
            "/user/topic/notifications/read",
            "/user/topic/notifications/deleted");

    private static final Pattern CHAT_ROOM_TOPIC = Pattern.compile("/topic/(?:ai-)?chat\\.(\\d{1,18})");

    private final SessionService sessionService;
    private final ChatRoomRepository chatRoomRepository;
    private final ChatRoomAccessService chatRoomAccessService;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        
        if (accessor != null) {
            log.debug("STOMP Message - Command: {}", accessor.getCommand());
            
            if (StompCommand.CONNECT.equals(accessor.getCommand())) {
                String sessionId = extractSessionIdFromHeaders(accessor);
                log.debug("STOMP CONNECT - SessionId: {}", sessionId != null ? "EXISTS" : "NULL");
                
                if (sessionId != null) {
                    Long userId = sessionService.getUserIdFromSession(sessionId);
                    if (userId != null) {
                        accessor.setUser(new StompPrincipal(userId.toString()));
                        
                        if (accessor.getSessionAttributes() != null) {
                            accessor.getSessionAttributes().put("userId", userId);
                            log.debug("STOMP CONNECT - 사용자 ID {} 설정 완료", userId);
                        } else {
                            log.debug("STOMP CONNECT - SessionAttributes가 null");
                        }
                    } else {
                        log.debug("STOMP CONNECT - 세션에서 사용자 ID 조회 실패");
                    }
                } else {
                    log.debug("STOMP CONNECT - 세션 ID 없음");
                }
            }

            enforceDestinationAccess(accessor);
        }
        
        return message;
    }

    private void enforceDestinationAccess(StompHeaderAccessor accessor) {
        StompCommand command = accessor.getCommand();
        if (command == null) {
            return; // heartbeat
        }

        // 브로커는 STOMP 명령이 아니라 메시지 타입으로 분기하므로, 클라이언트가 보낸 MESSAGE 프레임도 발행으로 처리된다.
        // 클라이언트가 보낼 수 있는 명령만 통과시킨다.
        if (!CLIENT_COMMANDS.contains(command)) {
            log.warn("STOMP {} denied: not a client command", command);
            throw new AccessDeniedException("Unsupported STOMP command.");
        }

        String destination = accessor.getDestination();
        if (StompCommand.SEND.equals(command)) {
            requireAuthenticated(accessor, command, destination);
            if (destination == null || !destination.startsWith("/app/")) {
                log.warn("STOMP SEND denied for destination {}", destination);
                throw new AccessDeniedException("Sending to this destination is not allowed.");
            }
            return;
        }

        if (StompCommand.SUBSCRIBE.equals(command)) {
            Long userId = requireAuthenticated(accessor, command, destination);
            requireSubscribeAccess(userId, destination);
        }
    }

    private Long requireAuthenticated(StompHeaderAccessor accessor, StompCommand command, String destination) {
        Long userId = authenticatedUserId(accessor);
        if (userId != null) {
            return userId;
        }
        log.warn("STOMP {} denied for unauthenticated destination {}", command, destination);
        throw new AccessDeniedException("Authentication is required for " + destination);
    }

    private Long authenticatedUserId(StompHeaderAccessor accessor) {
        Principal principal = accessor.getUser();
        if (principal != null && principal.getName() != null) {
            try {
                return Long.parseLong(principal.getName());
            } catch (NumberFormatException e) {
                log.debug("STOMP principal is not a numeric user id: {}", principal.getName());
            }
        }

        if (accessor.getSessionAttributes() == null) {
            return null;
        }
        Object userId = accessor.getSessionAttributes().get("userId");
        return userId instanceof Long ? (Long) userId : null;
    }

    // 허용 목록과 정확히 일치하는 목적지만 구독할 수 있다. 와일드카드와 다른 사용자의 큐는 여기서 걸러진다.
    private void requireSubscribeAccess(Long userId, String destination) {
        if (destination != null && SHARED_SUBSCRIPTIONS.contains(destination)) {
            return;
        }

        Matcher chatRoomTopic = CHAT_ROOM_TOPIC.matcher(destination == null ? "" : destination);
        if (!chatRoomTopic.matches()) {
            log.warn("STOMP SUBSCRIBE denied. userId={}, destination={}", userId, destination);
            throw new AccessDeniedException("Subscribing to this destination is not allowed.");
        }

        ChatRoom chatRoom = chatRoomRepository.findById(Long.parseLong(chatRoomTopic.group(1)))
                .orElseThrow(() -> new AccessDeniedException("Chat room not found."));
        if (chatRoomAccessService.canAccess(chatRoom, userId)) {
            return;
        }
        log.warn("STOMP SUBSCRIBE denied. userId={}, destination={}", userId, destination);
        throw new AccessDeniedException("Chat room subscription is not allowed.");
    }

    private String extractSessionIdFromHeaders(StompHeaderAccessor accessor) {
        String sessionId = accessor.getFirstNativeHeader("sessionId");
        if (sessionId != null) {
            log.debug("Found sessionId header: {}", sessionId);
            return sessionId;
        }
        
        String cookie = accessor.getFirstNativeHeader("Cookie");
        log.debug("STOMP Cookie Header: {}", cookie);
        
        if (cookie != null) {
            String[] cookies = cookie.split(";");
            for (String c : cookies) {
                String[] parts = c.trim().split("=", 2);
                if (parts.length == 2 && "FAIRPLAY_SESSION".equals(parts[0])) {
                    log.debug("Found FAIRPLAY_SESSION in STOMP: {}", parts[1]);
                    return parts[1];
                }
            }
        }
        
        log.debug("FAIRPLAY_SESSION not found in STOMP headers");
        return null;
    }
}
