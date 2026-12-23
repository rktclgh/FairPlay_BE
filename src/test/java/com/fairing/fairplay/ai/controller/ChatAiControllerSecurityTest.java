package com.fairing.fairplay.ai.controller;

import com.fairing.fairplay.ai.service.ChatAiService;
import com.fairing.fairplay.core.config.SecurityConfig;
import com.fairing.fairplay.core.service.SessionService;
import com.fairing.fairplay.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.mapping.JpaMetamodelMappingContext;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ChatAiController.class)
@Import(SecurityConfig.class)
class ChatAiControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ChatAiService chatAiService;

    @MockitoBean
    private SessionService sessionService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private JpaMetamodelMappingContext jpaMetamodelMappingContext;

    @Test
    void ordinaryUserCannotUseLlmProxy() throws Exception {
        chatAs("COMMON").andExpect(status().isForbidden());

        verifyNoInteractions(chatAiService);
    }

    @Test
    void adminCanUseIt() throws Exception {
        when(chatAiService.chat(any())).thenReturn("ok");

        chatAs("ADMIN").andExpect(status().isOk());
    }

    private ResultActions chatAs(String role) throws Exception {
        return mockMvc.perform(post("/api/ai/chat")
                .with(user("tester").authorities(new SimpleGrantedAuthority(role)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"messages\":[{\"role\":\"USER\",\"content\":\"hi\"}]}"));
    }
}
