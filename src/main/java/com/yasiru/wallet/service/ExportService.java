package com.yasiru.wallet.service;

import static com.yasiru.wallet.service.XlsxBuilder.bold;
import static com.yasiru.wallet.service.XlsxBuilder.header;
import static com.yasiru.wallet.service.XlsxBuilder.money;
import static com.yasiru.wallet.service.XlsxBuilder.moneyBold;
import static com.yasiru.wallet.service.XlsxBuilder.text;
import static com.yasiru.wallet.service.XlsxBuilder.title;

import com.yasiru.wallet.model.BillEntry;
import com.yasiru.wallet.model.Income;
import com.yasiru.wallet.model.Saving;
import com.yasiru.wallet.repo.BillEntryRepository;
import com.yasiru.wallet.repo.ExpenseRepository;
import com.yasiru.wallet.repo.IncomeRepository;
import com.yasiru.wallet.repo.SavingRepository;
import com.yasiru.wallet.web.dto.Views.BillView;
import com.yasiru.wallet.web.dto.Views.ExpenseView;
import com.yasiru.wallet.web.dto.Views.MonthReport;
import com.yasiru.wallet.web.dto.Views.PotLine;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

/** CSV export of a month or a year, and an .xlsx workbook with one tab per month. */
@Service
public class ExportService {
    private final Households households;
    private final ExpenseRepository expenses;
    private final IncomeRepository incomes;
    private final BillEntryRepository bills;
    private final SavingRepository savings;
    private final ExpenseService expenseService;
    private final ReportService reports;
    private final BillService billService;
    private final MoneyService moneyService;
    private final Clock clock;

    public ExportService(Households households, ExpenseRepository expenses, IncomeRepository incomes,
                         BillEntryRepository bills, SavingRepository savings, ExpenseService expenseService,
                         ReportService reports, BillService billService, MoneyService moneyService, Clock clock) {
        this.households = households;
        this.expenses = expenses;
        this.incomes = incomes;
        this.bills = bills;
        this.savings = savings;
        this.expenseService = expenseService;
        this.reports = reports;
        this.billService = billService;
        this.moneyService = moneyService;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ xlsx
    /** Months of {@code year} up to the current month that hold any data (at least one month is always returned). */
    public List<YearMonth> monthsWithData(int year) {
        YearMonth now = YearMonth.now(clock);
        List<YearMonth> out = new ArrayList<>();
        for (int m = 1; m <= 12; m++) {
            YearMonth ym = YearMonth.of(year, m);
            if (ym.isAfter(now)) break;
            MonthReport r = reports.month(ym);
            boolean any = r.income().signum() != 0 || r.billsTotal().signum() != 0 || r.spending().signum() != 0 || r.savings().signum() != 0;
            if (any) out.add(ym);
        }
        if (out.isEmpty()) out.add(year == now.getYear() ? now : YearMonth.of(year, 1));
        return out;
    }

    /** One tab per month, laid out like the household's own sheet: income, bills, Bal 1, plan, expenses. */
    public byte[] workbook(List<YearMonth> months) {
        List<XlsxBuilder.Sheet> sheets = new ArrayList<>();
        for (YearMonth ym : months) sheets.add(monthSheet(ym));
        try {
            return XlsxBuilder.build(sheets);
        } catch (IOException e) {
            throw new IllegalStateException("Could not build workbook", e);
        }
    }

    static String monthTitle(YearMonth ym) {
        return ym.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + ym.getYear();
    }

    XlsxBuilder.Sheet monthSheet(YearMonth ym) {
        MonthReport r = reports.month(ym);
        List<Income> inc = moneyService.incomeFor(ym);
        List<BillView> bl = billService.list(ym);
        List<ExpenseView> ex = expenseService.forMonth(ym);

        XlsxBuilder.Sheet s = new XlsxBuilder.Sheet(monthTitle(ym), 28, 30, 16, 16, 16);
        s.row(title(monthTitle(ym)), title(""), title(""), title(""), title(""));
        s.blank();

        s.row(header("INCOME"), header("Source"), header("Type"), header("Amount"));
        for (Income i : inc) s.row(text(i.date.toString()), text(i.source == null ? "" : i.source), text(i.type.name()), money(i.amount));
        s.row(bold("Total income"), null, null, moneyBold(r.income()));
        s.row(text("  Salary"), null, null, money(r.salary()));
        s.row(text("  Other income"), null, null, money(r.otherIncome()));
        s.blank();

        s.row(header("FIXED BILLS"), header("Amount"), header("Status"), header("Paid date"));
        for (BillView b : bl) {
            s.row(text(b.name()), money(b.amount()), text(b.status().equals("PAID") ? "Paid" : "Pending"), text(b.paidDate() == null ? "" : b.paidDate().toString()));
        }
        s.row(bold("Perm bill total"), moneyBold(r.billsTotal()));
        s.row(text("  Paid"), money(r.billsPaid()));
        s.row(text("  Pending"), money(r.billsPending()));
        s.blank();

        s.row(bold("Bal 1 (income - bills)"), moneyBold(r.balanceAfterBills()));
        s.blank();

        s.row(header("PLAN"), header("Planned"), header("Spent"), header("Remaining"));
        s.row(text("Savings"), money(r.savings()));
        for (PotLine p : r.pots()) s.row(text(p.name()), money(p.budget()), money(p.spent()), money(p.remaining()));
        s.row(bold("Not planned yet"), moneyBold(r.unallocated()));
        s.blank();

        s.row(header("EXPENSES"), header("Description"), header("Pot"), header("Category"), header("Amount"));
        for (ExpenseView e : ex) s.row(text(e.date().toString()), text(e.description()), text(e.potName()), text(e.categoryName()), money(e.amount()));
        s.row(bold("Total spending"), null, null, null, moneyBold(r.spending()));
        s.blank();
        s.row(bold("Money left"), moneyBold(r.moneyLeft()));
        return s;
    }

    // ------------------------------------------------------------------- csv
    /**
     * @param expensesOnly true = only expenses in the same layout /api/import reads (date, description, amount, pot, category);
     *                     false = income, bills, expenses and savings
     */
    public String export(LocalDate from, LocalDate to, boolean expensesOnly) {
        Long h = households.id();
        List<ExpenseView> ex = expenseService.views(expenses.findByHouseholdIdAndDateBetweenOrderByDateAscIdAsc(h, from, to));
        StringBuilder sb = new StringBuilder();
        if (expensesOnly) {
            row(sb, "date", "description", "amount", "pot", "category");
            for (ExpenseView e : ex) row(sb, e.date(), e.description(), e.amount(), e.potName(), e.categoryName());
            return sb.toString();
        }
        row(sb, "type", "month", "date", "description", "amount", "pot", "category", "status");
        for (Income i : incomes.findByHouseholdIdAndDateBetweenOrderByDateAscIdAsc(h, from, to)) {
            row(sb, "INCOME", YearMonth.from(i.date), i.date, (i.source == null ? "" : i.source) + (i.note == null || i.note.isBlank() ? "" : " - " + i.note),
                    i.amount, "", "", i.type);
        }
        List<String> months = new ArrayList<>();
        for (YearMonth m = YearMonth.from(from); !m.isAfter(YearMonth.from(to)); m = m.plusMonths(1)) months.add(m.toString());
        for (BillEntry b : bills.findByHouseholdIdAndMonthInOrderByIdAsc(h, months)) {
            row(sb, "BILL", b.month, b.paidDate == null ? "" : b.paidDate, b.name, b.amount, "", "", b.status);
        }
        for (ExpenseView e : ex) {
            row(sb, "EXPENSE", YearMonth.from(e.date()), e.date(), e.description(), e.amount(), e.potName(), e.categoryName(), "");
        }
        for (Saving s : savings.findByHouseholdIdAndMonthInOrderByIdAsc(h, months)) {
            row(sb, "SAVING", s.month, "", s.note == null ? "" : s.note, s.amount, "", "", "");
        }
        return sb.toString();
    }

    private static void row(StringBuilder sb, Object... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(cell(cells[i]));
        }
        sb.append("\r\n");
    }

    static String cell(Object o) {
        String s = o == null ? "" : o.toString();
        // stop spreadsheet formula injection from text such as "=1+1"
        if (!s.isEmpty() && "=+@".indexOf(s.charAt(0)) >= 0) s = "'" + s;
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            s = "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
