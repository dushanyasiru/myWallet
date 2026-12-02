package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.Notification;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
    List<Notification> findByHouseholdIdOrderByCreatedAtDesc(Long householdId);
    boolean existsByHouseholdIdAndTypeAndMonth(Long householdId, String type, String month);
}
