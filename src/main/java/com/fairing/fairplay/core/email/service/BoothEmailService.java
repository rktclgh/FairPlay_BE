package com.fairing.fairplay.core.email.service;

import com.fairing.fairplay.admin.repository.EmailTemplatesRepository;
import com.fairing.fairplay.core.util.EmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import java.text.DecimalFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@Slf4j
public class BoothEmailService extends AbstractEmailService {

    private static final Pattern CANCEL_LINK = Pattern.compile("href=\"[^\"]*/booth/cancel\\?[^\"]*\"");

    public BoothEmailService(EmailSender emailSender,
            EmailTemplatesRepository emailTemplatesRepository) {
        super(emailSender, emailTemplatesRepository);
    }

    public void sendRejectionEmail(String to, String eventTitle, String boothTitle, String reason) {
        send(to, "rejection", eventTitle, boothTitle, reason);
    }

    public void sendApprovalEmail(String to, String eventTitle, String boothTitle, String boothEmail,
            String tempPassword, String boothTypeName, String boothSize, Integer price, Long applicationId,
            String cancelUrl) {
        send(to, "approval", eventTitle, boothTitle, boothEmail, tempPassword, boothTypeName, boothSize, price,
                applicationId, cancelUrl);
    }

    public void sendCancelConfirmationEmail(String to, String eventTitle, String boothTitle, String cancelReason) {
        send(to, "cancel", eventTitle, boothTitle, cancelReason);
    }

    @Override
    protected EmailContent createEmailContent(Object... params) {
        String type = (String) params[0];
        String eventTitle = HtmlUtils.htmlEscape((String) params[1]);
        String boothTitle = HtmlUtils.htmlEscape((String) params[2]);
        String subject;
        String htmlContent;

        if ("rejection".equals(type)) {
            String reason = HtmlUtils.htmlEscape((String) params[3]);
            subject = "[FairPlay] 부스 등록 신청이 반려되었습니다.";
            htmlContent = buildHtmlContent("booth-rejection.html", "logo", eventTitle, boothTitle, reason);
        } else if ("approval".equals(type)) {
            String boothEmail = HtmlUtils.htmlEscape((String) params[3]);
            String tempPassword = HtmlUtils.htmlEscape((String) params[4]);
            String boothTypeName = HtmlUtils.htmlEscape((String) params[5]);
            String boothSize = HtmlUtils.htmlEscape((String) params[6]);
            Integer price = (Integer) params[7];
            Long applicationId = (Long) params[8];
            subject = "[FairPlay] 부스 등록 신청이 승인되었습니다! 계정 안내 및 결제 요청";
            htmlContent = buildHtmlContent("booth-approval.html", "logo", eventTitle, boothTitle, boothEmail, tempPassword, boothTypeName, boothSize, formatPrice(price), applicationId);
            htmlContent = replaceCancelLink(htmlContent, (String) params[9]);

        } else if ("cancel".equals(type)) {
            String cancelReason = HtmlUtils.htmlEscape((String) params[3]);
            subject = "[FairPlay] 부스 취소 확인";
            htmlContent = buildHtmlContent("booth-cancel.html", "logo", eventTitle, boothTitle, cancelReason);
        } else {
            throw new IllegalArgumentException("Unsupported email type: " + type);
        }

        return new EmailContent(subject, htmlContent, "logo", "/etc/logo.png");
    }

    /**
     * 템플릿은 DB(email_templates)에 저장되어 있어 배포만으로 바뀌지 않는다.
     * 템플릿의 부스 취소 링크를 찾아 서명 토큰이 담긴 링크로 바꾼다.
     */
    private String replaceCancelLink(String html, String cancelUrl) {
        Matcher matcher = CANCEL_LINK.matcher(html);
        if (!matcher.find()) {
            log.warn("부스 승인 이메일 템플릿에서 취소 링크를 찾지 못했습니다.");
            return html;
        }
        return matcher.replaceAll(Matcher.quoteReplacement("href=\"" + HtmlUtils.htmlEscape(cancelUrl) + "\""));
    }

    private String buildHtmlContent(String templateFileName, Object... args) {
        String template = loadTemplate(templateFileName);
        try {
            return String.format(template, args);
        } catch (java.util.UnknownFormatConversionException e) {
            log.error("Invalid format specifier in template '{}': {}. Template content: {}", 
                     templateFileName, e.getMessage(), template);
            throw new RuntimeException("이메일 템플릿 형식 오류: " + templateFileName + " - " + e.getMessage(), e);
        } catch (Exception e) {
            log.error("Error formatting template '{}': {}. Template content: {}", 
                     templateFileName, e.getMessage(), template);
            throw new RuntimeException("이메일 템플릿 처리 오류: " + templateFileName, e);
        }
    }

    /**
     * 가격 포맷팅 (천 단위 구분자 추가)
     */
    private String formatPrice(Integer amount) {
        if (amount == null) return "0";
        DecimalFormat formatter = new DecimalFormat("#,###");
        return formatter.format(amount);
    }
}
