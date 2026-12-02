package com.yasiru.wallet.web;

import com.yasiru.wallet.model.Notification;
import com.yasiru.wallet.repo.NotificationRepository;
import com.yasiru.wallet.service.ApiException;
import com.yasiru.wallet.service.Households;
import com.yasiru.wallet.service.MonthEndReminder;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
    private final NotificationRepository repo;
    private final Households households;
    private final MonthEndReminder reminder;

    public NotificationController(NotificationRepository repo, Households households, MonthEndReminder reminder) {
        this.repo = repo;
        this.households = households;
        this.reminder = reminder;
    }

    @GetMapping
    public List<Notification> list() {
        reminder.catchUp();
        return repo.findByHouseholdIdOrderByCreatedAtDesc(households.id());
    }

    @PostMapping("/{id}/read")
    public Notification read(@PathVariable Long id) {
        Notification n = repo.findById(id).orElseThrow(() -> ApiException.notFound("Notification"));
        if (!n.householdId.equals(households.id())) throw ApiException.notFound("Notification");
        if (n.readAt == null) n.readAt = Instant.now();
        return repo.save(n);
    }
}
