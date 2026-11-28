package phucuong.ht.common.mail;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Liên kết trong email chỉ xuất hiện khi tên miền FE được cấu hình qua môi trường. */
@Component
public class MailSiteLinks {

    private final String baseUrl;

    public MailSiteLinks(@Value("${APP_FRONTEND_BASE_URL:}") String baseUrl) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
    }

    public String append(String body, String label, String path) {
        if (baseUrl.isBlank()) {
            return body;
        }
        return body + "\n\n" + label + ": " + baseUrl + path;
    }
}
