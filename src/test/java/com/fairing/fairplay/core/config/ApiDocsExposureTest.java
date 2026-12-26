package com.fairing.fairplay.core.config;

import com.fairing.fairplay.core.controller.FileUploadController;
import com.fairing.fairplay.core.service.LocalFileService;
import com.fairing.fairplay.core.service.SessionService;
import com.fairing.fairplay.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.webmvc.api.OpenApiWebMvcResource;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springdoc.webmvc.ui.SwaggerConfig;
import org.springdoc.webmvc.ui.SwaggerWelcomeWebMvc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.mapping.JpaMetamodelMappingContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

// 테스트용 application.yml이 아니라 운영에 나가는 설정 파일을 읽는다.
@WebMvcTest(
        controllers = FileUploadController.class,
        properties = "spring.config.location=file:src/main/resources/application.yml")
@Import(SecurityConfig.class)
@ImportAutoConfiguration({
        SpringDocConfiguration.class, SpringDocConfigProperties.class, SpringDocWebMvcConfiguration.class,
        SwaggerConfig.class, SwaggerUiConfigProperties.class, SwaggerUiOAuthProperties.class})
class ApiDocsExposureTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LocalFileService localFileService;

    @MockitoBean
    private SessionService sessionService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private JpaMetamodelMappingContext jpaMetamodelMappingContext;

    @Autowired
    private ApplicationContext context;

    @Test
    void apiDocsHandlersAreNotRegisteredByDefault() {
        assertThat(context.getBeanNamesForType(OpenApiWebMvcResource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(SwaggerWelcomeWebMvc.class)).isEmpty();
    }

    @Test
    void apiDocsRequireAuthentication() throws Exception {
        for (String path : new String[] {
                "/v3/api-docs", "/v3/api-docs/swagger-config", "/v3/api-docs.yaml",
                "/swagger-ui.html", "/swagger-ui/index.html"}) {
            assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getStatus())
                    .as(path)
                    .isBetween(400, 499);
        }
    }
}
