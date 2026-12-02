package com.yasiru.wallet.service;

import com.yasiru.wallet.model.Income;
import com.yasiru.wallet.model.Saving;
import com.yasiru.wallet.repo.IncomeRepository;
import com.yasiru.wallet.repo.SavingRepository;
import com.yasiru.wallet.web.dto.Dtos.IncomeReq;
import com.yasiru.wallet.web.dto.Dtos.SavingReq;
import java.time.YearMonth;
import java.util.List;
import org.springframework.stereotype.Service;

/** Income entries and monthly savings. */
@Service
public class MoneyService {
    private final Households households;
    private final IncomeRepository incomes;
    private final SavingRepository savings;

    public MoneyService(Households households, IncomeRepository incomes, SavingRepository savings) {
        this.households = households;
        this.incomes = incomes;
        this.savings = savings;
    }

    // ---- income ----
    public List<Income> incomeFor(YearMonth ym) {
        return incomes.findByHouseholdIdAndDateBetweenOrderByDateAscIdAsc(households.id(), ym.atDay(1), ym.atEndOfMonth());
    }

    public Income createIncome(IncomeReq r) {
        Income i = new Income();
        i.householdId = households.id();
        return saveIncome(i, r);
    }

    public Income updateIncome(Long id, IncomeReq r) {
        return saveIncome(income(id), r);
    }

    public void deleteIncome(Long id) {
        incomes.delete(income(id));
    }

    private Income saveIncome(Income i, IncomeReq r) {
        i.date = r.date();
        i.type = r.type();
        i.source = r.source() == null || r.source().isBlank() ? (r.type().name().equals("SALARY") ? "Salary" : "Other") : r.source().trim();
        i.amount = Money.scale(r.amount());
        i.note = r.note();
        return incomes.save(i);
    }

    private Income income(Long id) {
        Income i = incomes.findById(id).orElseThrow(() -> ApiException.notFound("Income"));
        if (!i.householdId.equals(households.id())) throw ApiException.notFound("Income");
        return i;
    }

    // ---- savings ----
    public List<Saving> savingsFor(YearMonth ym) {
        return savings.findByHouseholdIdAndMonthOrderByIdAsc(households.id(), ym.toString());
    }

    public Saving createSaving(SavingReq r) {
        Money.parseMonth(r.month());
        Saving s = new Saving();
        s.householdId = households.id();
        return saveSaving(s, r);
    }

    public Saving updateSaving(Long id, SavingReq r) {
        Money.parseMonth(r.month());
        return saveSaving(saving(id), r);
    }

    public void deleteSaving(Long id) {
        savings.delete(saving(id));
    }

    private Saving saveSaving(Saving s, SavingReq r) {
        s.month = r.month();
        s.amount = Money.scale(r.amount());
        s.note = r.note();
        return savings.save(s);
    }

    private Saving saving(Long id) {
        Saving s = savings.findById(id).orElseThrow(() -> ApiException.notFound("Saving"));
        if (!s.householdId.equals(households.id())) throw ApiException.notFound("Saving");
        return s;
    }
}
