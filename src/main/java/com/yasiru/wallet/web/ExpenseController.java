package com.yasiru.wallet.web;

import com.yasiru.wallet.service.ExpenseService;
import com.yasiru.wallet.service.Money;
import com.yasiru.wallet.web.dto.Dtos.ExpenseReq;
import com.yasiru.wallet.web.dto.Views.CategorySuggestion;
import com.yasiru.wallet.web.dto.Views.ExpenseView;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/expenses")
public class ExpenseController {
    private final ExpenseService expenses;

    public ExpenseController(ExpenseService expenses) {
        this.expenses = expenses;
    }

    /** ?ym=2026-11 for a month, otherwise the most recent {@code recent} entries (default 10). */
    @GetMapping
    public List<ExpenseView> list(@RequestParam(required = false) String ym, @RequestParam(defaultValue = "10") int recent) {
        return ym != null ? expenses.forMonth(Money.parseMonth(ym)) : expenses.recent(recent);
    }

    @PostMapping
    public ExpenseView create(@Valid @RequestBody ExpenseReq r) {
        return expenses.create(r);
    }

    @PutMapping("/{id}")
    public ExpenseView update(@PathVariable Long id, @Valid @RequestBody ExpenseReq r) {
        return expenses.update(id, r);
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        expenses.delete(id);
    }

    @GetMapping("/suggest")
    public ResponseEntity<CategorySuggestion> suggest(@RequestParam String q) {
        return expenses.suggest(q).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }
}
