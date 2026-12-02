package com.yasiru.wallet.service;

import com.yasiru.wallet.model.BillEntry;
import com.yasiru.wallet.model.BillStatus;
import com.yasiru.wallet.model.Income;
import com.yasiru.wallet.model.IncomeType;
import com.yasiru.wallet.model.Pot;
import com.yasiru.wallet.model.Saving;
import com.yasiru.wallet.repo.BillEntryRepository;
import com.yasiru.wallet.repo.ExpenseRepository;
import com.yasiru.wallet.repo.IncomeRepository;
import com.yasiru.wallet.repo.SavingRepository;
import com.yasiru.wallet.web.dto.Views.CategoryLine;
import com.yasiru.wallet.web.dto.Views.MonthReport;
import com.yasiru.wallet.web.dto.Views.PotLine;
import com.yasiru.wallet.web.dto.Views.YearReport;
import com.yasiru.wallet.web.dto.Views.YearRow;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Every figure is computed here from the underlying entries (expenses, income, bill entries, savings,
 * loans). Nothing is stored or typed in, so totals cannot drift.
 */
@Service
public class ReportService {
    private final Households households;
    private final ExpenseRepository expenses;
    private final IncomeRepository incomes;
    private final BillEntryRepository billEntries;
    private final SavingRepository savings;
    private final CatalogService catalog;
    private final BillService bills;
    private final ExpenseService expenseService;
    private final LoanService loans;
    private final Clock clock;

    public ReportService(Households households, ExpenseRepository expenses, IncomeRepository incomes,
                         BillEntryRepository billEntries, SavingRepository savings, CatalogService catalog,
                         BillService bills, ExpenseService expenseService, LoanService loans, Clock clock) {
        this.households = households;
        this.expenses = expenses;
        this.incomes = incomes;
        this.billEntries = billEntries;
        this.savings = savings;
        this.catalog = catalog;
        this.bills = bills;
        this.expenseService = expenseService;
        this.loans = loans;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ month
    public MonthReport month(YearMonth ym) {
        Long h = households.id();
        if (!ym.isBefore(YearMonth.now(clock))) bills.ensureMonth(ym);
        LocalDate from = ym.atDay(1), to = ym.atEndOfMonth();
        YearMonth prev = ym.minusMonths(1);

        List<Income> inc = incomes.findByHouseholdIdAndDateBetweenOrderByDateAscIdAsc(h, from, to);
        BigDecimal salary = Money.sum(inc.stream().filter(i -> i.type == IncomeType.SALARY).toList(), i -> i.amount);
        BigDecimal other = Money.sum(inc.stream().filter(i -> i.type != IncomeType.SALARY).toList(), i -> i.amount);
        BigDecimal income = salary.add(other);

        List<BillEntry> be = billEntries.findByHouseholdIdAndMonthOrderByIdAsc(h, ym.toString());
        BigDecimal billsTotal = Money.sum(be, b -> b.amount);
        BigDecimal billsPaid = Money.sum(be.stream().filter(b -> b.status == BillStatus.PAID).toList(), b -> b.amount);
        BigDecimal billsPending = billsTotal.subtract(billsPaid);

        Map<Long, BigDecimal> spentByPot = sums(expenses.sumByPot(h, from, to));
        BigDecimal spending = Money.sum(new ArrayList<>(spentByPot.values()), v -> v);
        List<PotLine> pots = potLines(ym, spentByPot);
        BigDecimal budgetTotal = Money.sum(pots, PotLine::budget);

        BigDecimal saved = Money.sum(savings.findByHouseholdIdAndMonthOrderByIdAsc(h, ym.toString()), s -> s.amount);
        BigDecimal left = Money.scale(income.subtract(billsTotal).subtract(spending).subtract(saved));

        Map<Long, BigDecimal> prevByCat = sums(expenses.sumByCategory(h, prev.atDay(1), prev.atEndOfMonth()));
        BigDecimal prevSpending = Money.sum(new ArrayList<>(prevByCat.values()), v -> v);
        List<CategoryLine> cats = categoryLines(sums(expenses.sumByCategory(h, from, to)), prevByCat);

        var top = expenseService.views(expenses.findByHouseholdIdAndDateBetweenOrderByAmountDescIdAsc(h, from, to, PageRequest.of(0, 10)));
        var pending = be.stream().filter(b -> b.status == BillStatus.PENDING).map(BillService::view).toList();

        // planning: "Bal 1" = income - bills; unallocated = Bal 1 - savings - pot budgets
        BigDecimal afterBills = Money.scale(income.subtract(billsTotal));
        BigDecimal unallocated = Money.scale(afterBills.subtract(saved).subtract(budgetTotal));
        return new MonthReport(ym.toString(), prev.toString(), income, salary, other, billsTotal, billsPaid, billsPending,
                spending, saved, budgetTotal, left, afterBills, unallocated, prevSpending, pots, cats, top, pending, loans.balances(true));
    }

    private List<CategoryLine> categoryLines(Map<Long, BigDecimal> cur, Map<Long, BigDecimal> prev) {
        Map<Long, String> names = catalog.categories().stream().collect(Collectors.toMap(c -> c.id, c -> c.name));
        Set<Long> ids = new LinkedHashSet<>(cur.keySet());
        ids.addAll(prev.keySet());
        List<CategoryLine> out = new ArrayList<>();
        for (Long id : ids) {
            BigDecimal c = Money.scale(cur.get(id)), p = Money.scale(prev.get(id));
            String trend = p.signum() == 0 && c.signum() > 0 ? "new" : c.compareTo(p) > 0 ? "up" : c.compareTo(p) < 0 ? "down" : "same";
            out.add(new CategoryLine(id, names.getOrDefault(id, "?"), c, p, Money.scale(c.subtract(p)), trend));
        }
        out.sort(Comparator.comparing(CategoryLine::amount).reversed().thenComparing(CategoryLine::name));
        return out;
    }

    /** One line per active pot, plus any inactive pot that still has spending in the period. */
    private List<PotLine> potLines(YearMonth ym, Map<Long, BigDecimal> spentByPot) {
        List<Pot> all = catalog.pots();
        Map<Long, BigDecimal> budgets = catalog.effectiveBudgets(ym, all);
        List<PotLine> out = new ArrayList<>();
        for (Pot p : all) {
            BigDecimal spent = Money.scale(spentByPot.get(p.id));
            if (!p.active && spent.signum() == 0) continue;
            BigDecimal budget = budgets.get(p.id);
            out.add(new PotLine(p.id, p.name, budget, spent, Money.scale(budget.subtract(spent)), spent.compareTo(budget) > 0));
        }
        return out;
    }

    private static Map<Long, BigDecimal> sums(List<Object[]> rows) {
        Map<Long, BigDecimal> m = new HashMap<>();
        for (Object[] r : rows) m.put((Long) r[0], (BigDecimal) r[1]);
        return m;
    }

    // ------------------------------------------------------------------- year
    public YearReport year(int year) {
        Long h = households.id();
        List<String> months = new ArrayList<>();
        for (int m = 1; m <= 12; m++) months.add(YearMonth.of(year, m).toString());

        Map<String, BigDecimal> billsBy = new HashMap<>(), savingsBy = new HashMap<>(), incomeBy = new HashMap<>();
        for (BillEntry b : billEntries.findByHouseholdIdAndMonthInOrderByIdAsc(h, months)) billsBy.merge(b.month, b.amount, BigDecimal::add);
        for (Saving s : savings.findByHouseholdIdAndMonthInOrderByIdAsc(h, months)) savingsBy.merge(s.month, s.amount, BigDecimal::add);
        for (Income i : incomes.findByHouseholdIdAndDateBetweenOrderByDateAscIdAsc(h, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))) {
            incomeBy.merge(YearMonth.from(i.date).toString(), i.amount, BigDecimal::add);
        }

        List<YearRow> rows = new ArrayList<>();
        List<String> over = new ArrayList<>();
        for (String ymStr : months) {
            YearMonth ym = YearMonth.parse(ymStr);
            Map<Long, BigDecimal> spentByPot = sums(expenses.sumByPot(h, ym.atDay(1), ym.atEndOfMonth()));
            List<PotLine> pots = potLines(ym, spentByPot);
            BigDecimal spending = Money.sum(new ArrayList<>(spentByPot.values()), v -> v);
            BigDecimal inc = Money.scale(incomeBy.get(ymStr)), bl = Money.scale(billsBy.get(ymStr)), sv = Money.scale(savingsBy.get(ymStr));
            List<String> overPots = pots.stream().filter(PotLine::over).map(PotLine::name).toList();
            boolean isOver = !overPots.isEmpty();
            if (isOver) over.add(ymStr);
            rows.add(new YearRow(ymStr, inc, bl, spending, sv, Money.sum(pots, PotLine::budget),
                    Money.scale(inc.subtract(bl).subtract(spending).subtract(sv)), isOver, overPots));
        }
        YearRow totals = new YearRow(String.valueOf(year), Money.sum(rows, YearRow::income), Money.sum(rows, YearRow::bills),
                Money.sum(rows, YearRow::spending), Money.sum(rows, YearRow::savings), Money.sum(rows, YearRow::budget),
                Money.sum(rows, YearRow::left), !over.isEmpty(), List.of());
        return new YearReport(year, rows, totals, over);
    }
}
