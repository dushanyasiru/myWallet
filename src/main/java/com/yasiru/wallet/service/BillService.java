package com.yasiru.wallet.service;

import com.yasiru.wallet.model.BillEntry;
import com.yasiru.wallet.model.BillStatus;
import com.yasiru.wallet.model.BillTemplate;
import com.yasiru.wallet.repo.BillEntryRepository;
import com.yasiru.wallet.repo.BillTemplateRepository;
import com.yasiru.wallet.web.dto.Dtos.BillCreateReq;
import com.yasiru.wallet.web.dto.Dtos.BillTemplateReq;
import com.yasiru.wallet.web.dto.Dtos.BillUpdateReq;
import com.yasiru.wallet.web.dto.Views.BillView;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Fixed bills: a reusable template list plus one BillEntry per template per month.
 * Not @Transactional on purpose: ensureMonth must commit before it releases its lock,
 * otherwise two parallel requests could both create the month's entries.
 */
@Service
public class BillService {
    private final Households households;
    private final BillTemplateRepository templates;
    private final BillEntryRepository entries;
    private final Clock clock;
    private final Object lock = new Object();

    public BillService(Households households, BillTemplateRepository templates, BillEntryRepository entries, Clock clock) {
        this.households = households;
        this.templates = templates;
        this.entries = entries;
        this.clock = clock;
    }

    // ---- templates ----
    public List<BillTemplate> templates() {
        return templates.findByHouseholdIdOrderBySortOrderAscIdAsc(households.id());
    }

    /** Sum of default amounts of the active permanent bills (calculated, never stored). */
    public BigDecimal templatesTotal() {
        return Money.sum(templates().stream().filter(t -> t.active).toList(), t -> t.defaultAmount);
    }

    public BillTemplate createTemplate(BillTemplateReq r) {
        BillTemplate t = new BillTemplate();
        t.householdId = households.id();
        t.sortOrder = r.sortOrder() != null ? r.sortOrder() : templates().size() + 1;
        return save(t, r);
    }

    public BillTemplate updateTemplate(Long id, BillTemplateReq r) {
        return save(template(id), r);
    }

    private BillTemplate save(BillTemplate t, BillTemplateReq r) {
        t.name = r.name().trim();
        t.defaultAmount = Money.scale(r.defaultAmount());
        if (r.active() != null) t.active = r.active();
        if (r.sortOrder() != null) t.sortOrder = r.sortOrder();
        return templates.save(t);
    }

    public void deleteTemplate(Long id) {
        templates.delete(template(id));
    }

    private BillTemplate template(Long id) {
        BillTemplate t = templates.findById(id).orElseThrow(() -> ApiException.notFound("Bill template"));
        if (!t.householdId.equals(households.id())) throw ApiException.notFound("Bill template");
        return t;
    }

    // ---- monthly entries ----
    /** Creates the month's entries from active templates (default amount) if they do not exist yet. */
    public void ensureMonth(YearMonth ym) {
        Long h = households.id();
        synchronized (lock) {
            Set<Long> have = new HashSet<>();
            for (BillEntry e : entries.findByHouseholdIdAndMonthOrderByIdAsc(h, ym.toString())) {
                if (e.templateId != null) have.add(e.templateId);
            }
            for (BillTemplate t : templates.findByHouseholdIdAndActiveTrueOrderBySortOrderAscIdAsc(h)) {
                if (!have.contains(t.id)) entries.save(newEntry(t.id, t.name, ym, t.defaultAmount));
            }
        }
    }

    /** Entries for a month. Months before the current one are never auto-filled, so history stays as recorded. */
    public List<BillView> list(YearMonth ym) {
        if (!ym.isBefore(YearMonth.now(clock))) ensureMonth(ym);
        return entries.findByHouseholdIdAndMonthOrderByIdAsc(households.id(), ym.toString()).stream()
                .map(BillService::view).toList();
    }

    public BillView create(BillCreateReq r) {
        YearMonth ym = Money.parseMonth(r.month());
        return view(entries.save(newEntry(null, r.name().trim(), ym, Money.scale(r.amount()))));
    }

    public BillView update(Long id, BillUpdateReq r) {
        BillEntry e = entry(id);
        if (r.name() != null && !r.name().isBlank()) e.name = r.name().trim();
        if (r.amount() != null) e.amount = Money.scale(r.amount());
        if (r.status() != null) {
            e.status = r.status();
            if (r.status() == BillStatus.PAID) {
                e.paidDate = r.paidDate() != null ? r.paidDate() : (e.paidDate != null ? e.paidDate : LocalDate.now(clock));
            } else {
                e.paidDate = null;
            }
        } else if (r.paidDate() != null && e.status == BillStatus.PAID) {
            e.paidDate = r.paidDate();
        }
        return view(entries.save(e));
    }

    public void delete(Long id) {
        entries.delete(entry(id));
    }

    /**
     * Copy last month's bill amounts into {@code ym}: pending entries get last month's amount,
     * missing ones are created. Paid entries are never touched. Returns how many entries were created/updated.
     */
    public int copyFromPrevious(YearMonth ym) {
        Long h = households.id();
        int touched = 0;
        synchronized (lock) {
            ensureMonthLocked(ym);
            List<BillEntry> prev = entries.findByHouseholdIdAndMonthOrderByIdAsc(h, ym.minusMonths(1).toString());
            Map<Long, BillEntry> current = new HashMap<>();
            Set<String> oneOffNames = new HashSet<>();
            for (BillEntry e : entries.findByHouseholdIdAndMonthOrderByIdAsc(h, ym.toString())) {
                if (e.templateId != null) current.put(e.templateId, e);
                else oneOffNames.add(e.name.toLowerCase());
            }
            for (BillEntry p : prev) {
                if (p.templateId != null) {
                    BillEntry c = current.get(p.templateId);
                    if (c == null) {
                        entries.save(newEntry(p.templateId, p.name, ym, p.amount));
                        touched++;
                    } else if (c.status == BillStatus.PENDING && c.amount.compareTo(p.amount) != 0) {
                        c.amount = p.amount;
                        entries.save(c);
                        touched++;
                    }
                } else if (!oneOffNames.contains(p.name.toLowerCase())) {
                    entries.save(newEntry(null, p.name, ym, p.amount));
                    touched++;
                }
            }
        }
        return touched;
    }

    private void ensureMonthLocked(YearMonth ym) {
        ensureMonth(ym); // lock is reentrant
    }

    private BillEntry entry(Long id) {
        BillEntry e = entries.findById(id).orElseThrow(() -> ApiException.notFound("Bill"));
        if (!e.householdId.equals(households.id())) throw ApiException.notFound("Bill");
        return e;
    }

    private BillEntry newEntry(Long templateId, String name, YearMonth ym, BigDecimal amount) {
        BillEntry e = new BillEntry();
        e.householdId = households.id();
        e.templateId = templateId;
        e.name = name;
        e.month = ym.toString();
        e.amount = Money.scale(amount);
        return e;
    }

    public static BillView view(BillEntry e) {
        return new BillView(e.id, e.templateId, e.name, e.month, e.amount, e.status.name(), e.paidDate);
    }
}
