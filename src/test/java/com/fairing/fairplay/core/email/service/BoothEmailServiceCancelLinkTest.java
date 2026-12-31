package com.fairing.fairplay.core.email.service;

import com.fairing.fairplay.admin.entity.EmailTemplates;
import com.fairing.fairplay.admin.repository.EmailTemplatesRepository;
import com.fairing.fairplay.core.util.EmailSender;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BoothEmailServiceCancelLinkTest {

    private static final String CANCEL_URL = "https://fairplay.rktclgh.site/booth/cancel?applicationId=7&token=1.sig";

    @Test
    void approvalEmailLinkIsReplacedEvenWhenTheStoredTemplateHasAnOldLink() throws Exception {
        String current = Files.readString(Path.of("src/main/resources/email/booth-approval.html"));
        String old = current.replace("https://fairplay.rktclgh.site/booth/cancel", "http://localhost:5173/booth/cancel");

        for (String template : new String[] {current, old}) {
            assertThat(render(template))
                    .contains("href=\"https://fairplay.rktclgh.site/booth/cancel?applicationId=7&amp;token=1.sig\"")
                    .doesNotContain("localhost:5173");
        }
    }

    private static String render(String template) {
        EmailSender sender = mock(EmailSender.class);
        EmailTemplatesRepository repository = mock(EmailTemplatesRepository.class);
        EmailTemplates stored = mock(EmailTemplates.class);
        when(stored.getContent()).thenReturn(template);
        when(repository.findByName("booth-approval.html")).thenReturn(stored);

        new BoothEmailService(sender, repository).sendApprovalEmail(
                "to@example.com", "행사", "부스", "booth@example.com", "temp", "A", "3x3", 1000, 7L, CANCEL_URL);

        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(sender).send(eq("to@example.com"), any(), html.capture(), any(), any());
        return html.getValue();
    }
}
