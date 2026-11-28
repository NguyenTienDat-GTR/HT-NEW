package phucuong.ht.modules.auth.service;

import org.junit.jupiter.api.Test;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import phucuong.ht.common.mail.MailSiteLinks;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class PasswordOtpMailServiceTest {

    @Test
    void forgotOtpLinksToForgotPasswordPage() {
        JavaMailSender sender = mock(JavaMailSender.class);
        PasswordOtpMailService service = new PasswordOtpMailService(sender, new MailSiteLinks("https://system.example.vn/"));

        service.sendForgotOtp("user@example.vn", "user", "123456", 10);

        var sent = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(sent.capture());
        assertTrue(sent.getValue().getText().contains("https://system.example.vn/forgot-password"));
    }

    @Test
    void changeOtpLinksToChangePasswordPage() {
        JavaMailSender sender = mock(JavaMailSender.class);
        PasswordOtpMailService service = new PasswordOtpMailService(sender, new MailSiteLinks("https://system.example.vn"));

        service.sendOtp("user@example.vn", "user", "123456", 10);

        var sent = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(sent.capture());
        assertTrue(sent.getValue().getText().contains("https://system.example.vn/change-password"));
    }

    @Test
    void passwordChangedNoticeLinksToLogin() {
        JavaMailSender sender = mock(JavaMailSender.class);
        PasswordOtpMailService service = new PasswordOtpMailService(sender, new MailSiteLinks("https://system.example.vn"));

        service.sendPasswordChangedNotice("user@example.vn", "user");

        var sent = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(sent.capture());
        assertTrue(sent.getValue().getText().contains("https://system.example.vn/login"));
    }

    @Test
    void missingDomainDoesNotAddLink() {
        JavaMailSender sender = mock(JavaMailSender.class);
        PasswordOtpMailService service = new PasswordOtpMailService(sender, new MailSiteLinks(""));

        service.sendForgotOtp("user@example.vn", "user", "123456", 10);

        var sent = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(sent.capture());
        assertFalse(sent.getValue().getText().contains("http"));
    }
}
