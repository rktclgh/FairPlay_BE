package com.fairing.fairplay.core.controller;

import com.fairing.fairplay.common.exception.CustomException;
import com.fairing.fairplay.core.config.SecurityConfig;
import com.fairing.fairplay.core.dto.LoginResponse;
import com.fairing.fairplay.core.service.AuthRateLimitService;
import com.fairing.fairplay.core.service.AuthService;
import com.fairing.fairplay.core.service.RefreshTokenService;
import com.fairing.fairplay.core.service.SessionService;
import com.fairing.fairplay.user.dto.UserResponseDto;
import com.fairing.fairplay.user.repository.UserRepository;
import com.fairing.fairplay.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.mapping.JpaMetamodelMappingContext;
import org.springframework.mock.web.MockCookie;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AuthController.class)
@Import(SecurityConfig.class)
class AuthControllerSessionTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private AuthRateLimitService authRateLimitService;

    @MockitoBean
    private RefreshTokenService refreshTokenService;

    @MockitoBean
    private SessionService sessionService;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private JpaMetamodelMappingContext jpaMetamodelMappingContext;

    @Test
    void sessionReturnsAnonymousWithoutCookie() throws Exception {
        mockMvc.perform(get("/api/auth/session"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(false))
                .andExpect(jsonPath("$.user").doesNotExist());

        verify(sessionService, never()).getUserIdFromSession("missing");
    }

    @Test
    void sessionReturnsAnonymousForExpiredCookie() throws Exception {
        when(sessionService.getUserIdFromSession("expired")).thenReturn(null);

        mockMvc.perform(get("/api/auth/session")
                        .cookie(new MockCookie("FAIRPLAY_SESSION", "expired")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(false))
                .andExpect(jsonPath("$.user").doesNotExist());
    }

    @Test
    void sessionReturnsCurrentUserForValidCookie() throws Exception {
        UserResponseDto user = UserResponseDto.builder()
                .userId(10L)
                .email("admin@example.test")
                .name("Admin")
                .role("ADMIN")
                .build();

        when(sessionService.getUserIdFromSession("session-10")).thenReturn(10L);
        when(userService.getMyInfo(10L)).thenReturn(user);

        mockMvc.perform(get("/api/auth/session")
                        .cookie(new MockCookie("FAIRPLAY_SESSION", "session-10")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.user.userId").value(10))
                .andExpect(jsonPath("$.user.email").value("admin@example.test"))
                .andExpect(jsonPath("$.user.name").value("Admin"))
                .andExpect(jsonPath("$.user.role").value("ADMIN"));
    }

    @Test
    void rateLimitedLoginNeverChecksPassword() throws Exception {
        doThrow(new CustomException(HttpStatus.TOO_MANY_REQUESTS, "요청이 너무 많습니다."))
                .when(authRateLimitService).checkLogin("user@example.test", "203.0.113.9");

        mockMvc.perform(login("user@example.test"))
                .andExpect(status().isTooManyRequests());

        verifyNoInteractions(authService);
    }

    @Test
    void successfulLoginUsesRealClientIpAndResetsCounter() throws Exception {
        LoginResponse response = new LoginResponse("access", "refresh", 10L, "user@example.test", "COMMON", 4L, 1L);
        when(authService.login(any())).thenReturn(response);
        when(sessionService.createSession(any(), any(), any(), any(), any())).thenReturn("session-10");

        mockMvc.perform(login("user@example.test"))
                .andExpect(status().isOk())
                .andExpect(cookie().value("FAIRPLAY_SESSION", "session-10"));

        verify(authRateLimitService).checkLogin("user@example.test", "203.0.113.9");
        verify(authRateLimitService).resetLogin("user@example.test");
    }

    private MockHttpServletRequestBuilder login(String email) {
        return post("/api/auth/login")
                .header("X-Forwarded-For", "1.2.3.4, 203.0.113.9, 127.0.0.1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"secret-password\"}");
    }
}
