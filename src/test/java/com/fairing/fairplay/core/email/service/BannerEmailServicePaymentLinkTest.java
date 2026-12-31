package com.fairing.fairplay.core.email.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fairing.fairplay.admin.entity.EmailTemplates;
import com.fairing.fairplay.admin.repository.EmailTemplatesRepository;
import com.fairing.fairplay.core.util.EmailSender;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class BannerEmailServicePaymentLinkTest {

    @Test
    void approvalEmailLinksToThePaymentPageOnTheConfiguredSite() throws Exception {
        EmailSender sender = mock(EmailSender.class);
        EmailTemplatesRepository repository = mock(EmailTemplatesRepository.class);
        EmailTemplates stored = mock(EmailTemplates.class);
        when(stored.getContent())
                .thenReturn(Files.readString(Path.of("src/main/resources/email/banner-approval.html")));
        when(repository.findByName("banner-approval.html")).thenReturn(stored);

        new BannerEmailService(sender, repository, "https://app.example.test/")
                .sendApprovalWithPaymentEmail("to@example.com", "광고", "메인", 1000, 7L, "홍길동");

        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(sender).send(eq("to@example.com"), any(), html.capture(), any(), any());
        assertThat(html.getValue()).contains("https://app.example.test/banner/payment?applicationId=7");
    }
}
