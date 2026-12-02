package com.yasiru.wallet.service;

import com.yasiru.wallet.model.Category;
import com.yasiru.wallet.model.Pot;
import com.yasiru.wallet.model.PotBudget;
import com.yasiru.wallet.repo.CategoryRepository;
import com.yasiru.wallet.repo.ExpenseRepository;
import com.yasiru.wallet.repo.PotBudgetRepository;
import com.yasiru.wallet.repo.PotRepository;
import com.yasiru.wallet.web.dto.Dtos.BudgetReq;
import com.yasiru.wallet.web.dto.Dtos.CategoryReq;
import com.yasiru.wallet.web.dto.Dtos.PotReq;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Pots (with monthly budgets) and categories. */
@Service
public class CatalogService {
    private final Households households;
    private final PotRepository pots;
    private final PotBudgetRepository budgets;
    private final CategoryRepository categories;
    private final ExpenseRepository expenses;
    private final BillService bills;

    public CatalogService(Households households, PotRepository pots, PotBudgetRepository budgets,
                          CategoryRepository categories, ExpenseRepository expenses, BillService bills) {
        this.households = households;
        this.pots = pots;
        this.budgets = budgets;
        this.categories = categories;
        this.expenses = expenses;
        this.bills = bills;
    }

    // ---- pots ----
    public List<Pot> pots() {
        return pots.findByHouseholdIdOrderBySortOrderAscIdAsc(households.id());
    }

    public Pot pot(Long id) {
        Pot p = pots.findById(id).orElseThrow(() -> ApiException.notFound("Pot"));
        if (!p.householdId.equals(households.id())) throw ApiException.notFound("Pot");
        return p;
    }

    public Pot createPot(PotReq r) {
        Pot p = new Pot();
        p.householdId = households.id();
        apply(p, r);
        if (r.sortOrder() == null) p.sortOrder = pots().size() + 1;
        return pots.save(p);
    }

    public Pot updatePot(Long id, PotReq r) {
        Pot p = pot(id);
        apply(p, r);
        return pots.save(p);
    }

    private void apply(Pot p, PotReq r) {
        p.name = r.name().trim();
        p.defaultBudget = Money.scale(r.defaultBudget());
        if (r.active() != null) p.active = r.active();
        if (r.sortOrder() != null) p.sortOrder = r.sortOrder();
    }

    /** Pots that already hold expenses are only hidden, so history keeps its meaning. */
    @Transactional
    public void deletePot(Long id) {
        Pot p = pot(id);
        if (expenses.countByHouseholdIdAndPotId(households.id(), id) > 0) {
            p.active = false;
            pots.save(p);
        } else {
            budgets.deleteByPotId(id);
            pots.delete(p);
        }
    }

    // ---- budgets ----
    /** Budget per pot for a month: the explicit PotBudget row, otherwise the pot's default budget. */
    public Map<Long, BigDecimal> effectiveBudgets(YearMonth ym, List<Pot> allPots) {
        Map<Long, BigDecimal> explicit = new HashMap<>();
        for (PotBudget b : budgets.findByHouseholdIdAndMonth(households.id(), ym.toString())) {
            explicit.put(b.potId, b.amount);
        }
        Map<Long, BigDecimal> out = new HashMap<>();
        for (Pot p : allPots) out.put(p.id, Money.scale(explicit.getOrDefault(p.id, p.defaultBudget)));
        return out;
    }

    public Map<Long, BigDecimal> effectiveBudgets(YearMonth ym) {
        return effectiveBudgets(ym, pots());
    }

    public PotBudget setBudget(BudgetReq r) {
        Pot p = pot(r.potId());
        Money.parseMonth(r.month());
        PotBudget b = budgets.findByHouseholdIdAndPotIdAndMonth(households.id(), p.id, r.month()).orElseGet(() -> {
            PotBudget nb = new PotBudget();
            nb.householdId = households.id();
            nb.potId = p.id;
            nb.month = r.month();
            return nb;
        });
        b.amount = Money.scale(r.amount());
        return budgets.save(b);
    }

    /** New month: copy last month's budgets and bill amounts. */
    public Map<String, Object> copyLastMonth(YearMonth ym) {
        YearMonth prev = ym.minusMonths(1);
        List<Pot> all = pots();
        Map<Long, BigDecimal> prevBudgets = effectiveBudgets(prev, all);
        int budgetsCopied = 0;
        for (Pot p : all) {
            if (!p.active) continue;
            setBudget(new BudgetReq(ym.toString(), p.id, prevBudgets.get(p.id)));
            budgetsCopied++;
        }
        int billsTouched = bills.copyFromPrevious(ym);
        return Map.of("month", ym.toString(), "budgetsCopied", budgetsCopied, "billsCopied", billsTouched);
    }

    // ---- categories ----
    public List<Category> categories() {
        return categories.findByHouseholdIdOrderBySortOrderAscIdAsc(households.id());
    }

    public Category category(Long id) {
        Category c = categories.findById(id).orElseThrow(() -> ApiException.notFound("Category"));
        if (!c.householdId.equals(households.id())) throw ApiException.notFound("Category");
        return c;
    }

    public Category createCategory(CategoryReq r) {
        Category c = new Category();
        c.householdId = households.id();
        c.name = r.name().trim();
        c.sortOrder = r.sortOrder() != null ? r.sortOrder() : categories().size() + 1;
        return categories.save(c);
    }

    public Category updateCategory(Long id, CategoryReq r) {
        Category c = category(id);
        c.name = r.name().trim();
        if (r.active() != null) c.active = r.active();
        if (r.sortOrder() != null) c.sortOrder = r.sortOrder();
        return categories.save(c);
    }

    public void deleteCategory(Long id) {
        Category c = category(id);
        if (expenses.countByHouseholdIdAndCategoryId(households.id(), id) > 0) {
            c.active = false;
            categories.save(c);
        } else {
            categories.delete(c);
        }
    }
}
