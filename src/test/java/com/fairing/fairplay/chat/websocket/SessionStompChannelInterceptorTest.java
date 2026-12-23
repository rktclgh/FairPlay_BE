package com.fairing.fairplay.chat.websocket;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fairing.fairplay.chat.entity.ChatRoom;
import com.fairing.fairplay.chat.entity.TargetType;
import com.fairing.fairplay.chat.repository.ChatRoomRepository;
import com.fairing.fairplay.chat.service.ChatRoomAccessService;
import com.fairing.fairplay.core.service.SessionService;
import com.fairing.fairplay.user.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;

class SessionStompChannelInterceptorTest {

    private final ChatRoomRepository chatRoomRepository = mock(ChatRoomRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final ChatRoomAccessService chatRoomAccessService = new ChatRoomAccessService(userRepository);
    private final SessionStompChannelInterceptor interceptor =
            new SessionStompChannelInterceptor(mock(SessionService.class), chatRoomRepository, chatRoomAccessService);

    @Test
    void rejectsUnauthenticatedAppSend() {
        Message<byte[]> message = stompMessage(StompCommand.SEND, "/app/chat.sendMessage", null);

        assertThatThrownBy(() -> interceptor.preSend(message, null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void allowsAuthenticatedAppSend() {
        Message<byte[]> message = stompMessage(StompCommand.SEND, "/app/chat.sendMessage", new StompPrincipal("1"));

        assertThatCode(() -> interceptor.preSend(message, null))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsUnauthenticatedQrSubscribe() {
        Message<byte[]> message = stompMessage(StompCommand.SUBSCRIBE, "/topic/check-in/123", null);

        assertThatThrownBy(() -> interceptor.preSend(message, null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void rejectsUnauthenticatedChatSubscribe() {
        Message<byte[]> message = stompMessage(StompCommand.SUBSCRIBE, "/topic/chat.123", null);

        assertThatThrownBy(() -> interceptor.preSend(message, null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void rejectsAuthenticatedChatSubscribeForNonParticipant() {
        when(chatRoomRepository.findById(123L)).thenReturn(Optional.of(chatRoom(10L, 20L)));
        Message<byte[]> message = stompMessage(StompCommand.SUBSCRIBE, "/topic/chat.123", new StompPrincipal("30"));

        assertThatThrownBy(() -> interceptor.preSend(message, null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void allowsAuthenticatedChatSubscribeForParticipant() {
        when(chatRoomRepository.findById(123L)).thenReturn(Optional.of(chatRoom(10L, 20L)));
        Message<byte[]> message = stompMessage(StompCommand.SUBSCRIBE, "/topic/chat.123", new StompPrincipal("10"));

        assertThatCode(() -> interceptor.preSend(message, null))
                .doesNotThrowAnyException();
    }

    @Test
    void allowsAdminSubscribeToAdminInquiryWhenNotStoredTarget() {
        when(chatRoomRepository.findById(123L)).thenReturn(Optional.of(adminInquiryRoom(1092L, 1L)));
        when(userRepository.findByUserIdInAndRoleCode_Code(java.util.Set.of(10L), "ADMIN"))
                .thenReturn(java.util.List.of(mock(com.fairing.fairplay.user.entity.Users.class)));
        Message<byte[]> message = stompMessage(StompCommand.SUBSCRIBE, "/topic/chat.123", new StompPrincipal("10"));

        assertThatCode(() -> interceptor.preSend(message, null))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/topic/chat.123", "/topic/ai-chat.123", "/topic/chat-room-list", "/topic/notifications/broadcast",
            "/user/2/topic/notifications", "/queue/x", "/app", "app/chat.sendMessage"})
    void rejectsSendThatBypassesControllers(String destination) {
        assertDenied(StompCommand.SEND, destination);
    }

    @Test
    void rejectsSendWithoutDestination() {
        assertDenied(StompCommand.SEND, null);
        assertDenied(StompCommand.SUBSCRIBE, null);
    }

    @ParameterizedTest
    @EnumSource(value = StompCommand.class, names = {"MESSAGE", "CONNECTED", "RECEIPT", "ERROR"})
    void rejectsServerCommandsSentByClient(StompCommand command) {
        assertDenied(command, "/topic/chat.123");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/topic/**", "/topic/*", "/**", "/topic/chat.*", "/topic/chat.12?", "/topic/chat.{id}", "/topic/chat.",
            "/topic/chat.123/extra", "/topic/chat.+123", "/topic/chat.99999999999999999999",
            "/topic/notifications", "/topic/notifications-user5", "/topic/notifications/**",
            "/user/2/topic/notifications", "/user/topic/**", "/topic/check-in/1", "/app/topic/notifications"})
    void rejectsWildcardAndUnknownSubscriptions(String destination) {
        assertDenied(StompCommand.SUBSCRIBE, destination);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/topic/chat-room-list", "/topic/notifications/broadcast", "/user/topic/notifications",
            "/user/topic/notifications/read", "/user/topic/notifications/deleted"})
    void allowsEverySharedDestinationTheFrontendUses(String destination) {
        assertThatCode(() -> interceptor.preSend(
                stompMessage(StompCommand.SUBSCRIBE, destination, new StompPrincipal("1")), null))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/app/chat.sendMessage", "/app/ai-chat.sendMessage", "/app/ping",
            "/app/notifications/markRead", "/app/notifications/delete"})
    void allowsEverySendDestinationTheFrontendUses(String destination) {
        assertThatCode(() -> interceptor.preSend(
                stompMessage(StompCommand.SEND, destination, new StompPrincipal("1")), null))
                .doesNotThrowAnyException();
    }

    @Test
    void enforcesMembershipOnAiChatRoom() {
        when(chatRoomRepository.findById(123L)).thenReturn(Optional.of(chatRoom(10L, 20L)));

        assertDenied(StompCommand.SUBSCRIBE, "/topic/ai-chat.123");
        assertThatCode(() -> interceptor.preSend(
                stompMessage(StompCommand.SUBSCRIBE, "/topic/ai-chat.123", new StompPrincipal("10")), null))
                .doesNotThrowAnyException();
    }

    private void assertDenied(StompCommand command, String destination) {
        assertThatThrownBy(() -> interceptor.preSend(
                stompMessage(command, destination, new StompPrincipal("30")), null))
                .isInstanceOf(AccessDeniedException.class);
    }

    private Message<byte[]> stompMessage(StompCommand command, String destination, StompPrincipal principal) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setDestination(destination);
        accessor.setUser(principal);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private ChatRoom chatRoom(Long userId, Long targetId) {
        return ChatRoom.builder()
                .chatRoomId(123L)
                .userId(userId)
                .targetId(targetId)
                .build();
    }

    private ChatRoom adminInquiryRoom(Long userId, Long targetId) {
        return ChatRoom.builder()
                .chatRoomId(123L)
                .userId(userId)
                .targetType(TargetType.ADMIN)
                .targetId(targetId)
                .build();
    }
}
