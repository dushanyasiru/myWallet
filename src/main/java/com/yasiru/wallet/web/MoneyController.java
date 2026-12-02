package com.yasiru.wallet.web;

import com.yasiru.wallet.model.Income;
import com.yasiru.wallet.model.Saving;
import com.yasiru.wallet.service.Money;
import com.yasiru.wallet.service.MoneyService;
import com.yasiru.wallet.web.dto.Dtos.IncomeReq;
import com.yasiru.wallet.web.dto.Dtos.SavingReq;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.*;

/** Income (salary + other) and monthly savings. */
@RestController
@RequestMapping("/api")
public class MoneyController {
    private final MoneyService money;

    public MoneyController(MoneyService money) {
        this.money = money;
    }

    @GetMapping("/income")
    public List<Income> income(@RequestParam String ym) {
        return money.incomeFor(Money.parseMonth(ym));
    }

    @PostMapping("/income")
    public Income createIncome(@Valid @RequestBody IncomeReq r) {
        return money.createIncome(r);
    }

    @PutMapping("/income/{id}")
    public Income updateIncome(@PathVariable Long id, @Valid @RequestBody IncomeReq r) {
        return money.updateIncome(id, r);
    }

    @DeleteMapping("/income/{id}")
    public void deleteIncome(@PathVariable Long id) {
        money.deleteIncome(id);
    }

    @GetMapping("/savings")
    public List<Saving> savings(@RequestParam String ym) {
        return money.savingsFor(Money.parseMonth(ym));
    }

    @PostMapping("/savings")
    public Saving createSaving(@Valid @RequestBody SavingReq r) {
        return money.createSaving(r);
    }

    @PutMapping("/savings/{id}")
    public Saving updateSaving(@PathVariable Long id, @Valid @RequestBody SavingReq r) {
        return money.updateSaving(id, r);
    }

    @DeleteMapping("/savings/{id}")
    public void deleteSaving(@PathVariable Long id) {
        money.deleteSaving(id);
    }
}
