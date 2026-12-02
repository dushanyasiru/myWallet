package com.yasiru.wallet.web;

import com.yasiru.wallet.model.Category;
import com.yasiru.wallet.model.Pot;
import com.yasiru.wallet.model.PotBudget;
import com.yasiru.wallet.service.CatalogService;
import com.yasiru.wallet.service.Money;
import com.yasiru.wallet.web.dto.Dtos.BudgetReq;
import com.yasiru.wallet.web.dto.Dtos.CategoryReq;
import com.yasiru.wallet.web.dto.Dtos.PotReq;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class CatalogController {
    private final CatalogService catalog;

    public CatalogController(CatalogService catalog) {
        this.catalog = catalog;
    }

    // ---- pots ----
    @GetMapping("/pots")
    public List<Pot> pots() {
        return catalog.pots();
    }

    @PostMapping("/pots")
    public Pot createPot(@Valid @RequestBody PotReq r) {
        return catalog.createPot(r);
    }

    @PutMapping("/pots/{id}")
    public Pot updatePot(@PathVariable Long id, @Valid @RequestBody PotReq r) {
        return catalog.updatePot(id, r);
    }

    @DeleteMapping("/pots/{id}")
    public void deletePot(@PathVariable Long id) {
        catalog.deletePot(id);
    }

    /** potId -> budget for the month (explicit budget, else the pot's default). */
    @GetMapping("/pots/budgets")
    public Map<Long, BigDecimal> budgets(@RequestParam String ym) {
        return catalog.effectiveBudgets(Money.parseMonth(ym));
    }

    @PutMapping("/pots/budgets")
    public PotBudget setBudget(@Valid @RequestBody BudgetReq r) {
        return catalog.setBudget(r);
    }

    /** New month: copy last month's budgets and bill amounts. */
    @PostMapping("/pots/copy-last-month")
    public Map<String, Object> copyLastMonth(@RequestParam String ym) {
        return catalog.copyLastMonth(Money.parseMonth(ym));
    }

    // ---- categories ----
    @GetMapping("/categories")
    public List<Category> categories() {
        return catalog.categories();
    }

    @PostMapping("/categories")
    public Category createCategory(@Valid @RequestBody CategoryReq r) {
        return catalog.createCategory(r);
    }

    @PutMapping("/categories/{id}")
    public Category updateCategory(@PathVariable Long id, @Valid @RequestBody CategoryReq r) {
        return catalog.updateCategory(id, r);
    }

    @DeleteMapping("/categories/{id}")
    public void deleteCategory(@PathVariable Long id) {
        catalog.deleteCategory(id);
    }
}
