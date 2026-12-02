package com.yasiru.wallet.service;

import com.yasiru.wallet.model.BillStatus;
import com.yasiru.wallet.model.Notification;
import com.yasiru.wallet.repo.BillEntryRepository;
import com.yasiru.wallet.repo.NotificationRepository;
import com.yasiru.wallet.web.dto.Views.BillView;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * On the last day of each month, creates an in-app "Month-end report ready" notification that lists
 * the pending bills. Idempotent per month. Because the free Render plan sleeps, {@link #catchUp()}
 * is also called when notifications are read, so a missed run is made up in the first days of the next month.
 */
@Component
public class MonthEndReminder {
    public static final String TYPE = "MONTH_END";
    private static final Logger log = LoggerFactory.getLogger(MonthEndReminder.class);

    private final Households households;
    private final BillService bills;
    private final BillEntryRepository billEntries;
    private final NotificationRepository notifications;
    private final Clock clock;

    public MonthEndReminder(Households households, BillService bills, BillEntryRepository billEntries,
                            NotificationRepository notifications, Clock clock) {
        this.households = households;
        this.bills = bills;
        this.billEntries = billEntries;
        this.notifications = notifications;
        this.clock = clock;
    }

    @Scheduled(cron = "0 0 20 * * *", zone = "${app.time-zone:Asia/Colombo}")
    public void scheduled() {
        try {
            catchUp();
        } catch (RuntimeException e) {
            log.warn("Month-end reminder failed", e);
        }
    }

    public void catchUp() {
        LocalDate today = LocalDate.now(clock);
        YearMonth ym = YearMonth.from(today);
        if (today.equals(ym.atEndOfMonth())) create(ym);
        if (today.getDayOfMonth() <= 5) create(ym.minusMonths(1)); // missed because the app was asleep
    }

    /** @return true when a notification was created */
    public boolean create(YearMonth ym) {
        Long h = households.id();
        if (notifications.existsByHouseholdIdAndTypeAndMonth(h, TYPE, ym.toString())) return false;
        if (!ym.isBefore(YearMonth.now(clock))) bills.ensureMonth(ym);
        var all = billEntries.findByHouseholdIdAndMonthOrderByIdAsc(h, ym.toString());
        List<BillView> pending = all.stream()
                .filter(b -> b.status == BillStatus.PENDING).map(BillService::view).toList();
        String body = all.isEmpty() ? "No bills were recorded for this month."
                : pending.isEmpty() ? "All bills are paid."
                : "Pending bills (" + pending.size() + ", " + Money.rs(Money.sum(pending, BillView::amount)) + "): "
                + String.join("; ", pending.stream().map(b -> b.name() + " " + Money.rs(b.amount())).toList());
        Notification n = new Notification();
        n.householdId = h;
        n.type = TYPE;
        n.title = "Month-end report ready";
        n.body = (body.length() > 1900 ? body.substring(0, 1900) + "..." : body);
        n.month = ym.toString();
        notifications.save(n);
        return true;
    }
}
