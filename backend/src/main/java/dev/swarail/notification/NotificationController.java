package dev.swarail.notification;

import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="swarail.api.enabled",havingValue="true",matchIfMissing=true)
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
    private final NotificationService notifications;
    public NotificationController(NotificationService notifications) { this.notifications=notifications; }

    @GetMapping
    public List<NotificationService.Notification> list(@AuthenticationPrincipal Jwt jwt) {
        return notifications.list(UUID.fromString(jwt.getSubject()));
    }

    @PostMapping("/{id}/read")
    public NotificationService.Notification read(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {
        return notifications.markRead(UUID.fromString(jwt.getSubject()),id);
    }
}
