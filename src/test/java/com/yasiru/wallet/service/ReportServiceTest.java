package com.yasiru.wallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yasiru.wallet.model.*;
import com.yasiru.wallet.repo.*;
import com.yasiru.wallet.web.dto.Dtos.*;
import com.yasiru.wallet.web.dto.Views.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
@org.springframework.context.annotation.Import(ReportServiceTest.FixedClock.class)
class ReportServiceTest {
    @Autowired ReportService reports;
    @Autowired CatalogService catalog;
    @Autowired ExpenseService expenseService;
    @Autowired MoneyService money;
    @Autowired BillService bills;
    @Autowired LoanService loans;
    @Autowired ImportService imports;
    @Autowired ExportService exports;
    @Autowired MonthEndReminder reminder;
    @Autowired NotificationRepository notifications;
    @Autowired Households households;
    @Autowired ExpenseRepository expenseRepo;
    @Autowired IncomeRepository incomeRepo;
    @Autowired SavingRepository savingRepo;
    @Autowired BillEntryRepository billEntryRepo;
    @Autowired BillTemplateRepository templateRepo;
    @Autowired PotBudgetRepository budgetRepo;
    @Autowired PotRepository potRepo;
    @Autowired CategoryRepository categoryRepo;
    @Autowired LoanRepaymentRepository repaymentRepo;
    @Autowired LoanRepository loanRepo;

    Pot commercial, peoples;
    Category transport, groceries;
    static final YearMonth NOV = YearMonth.of(2026, 11);
    static final YearMonth OCT = YearMonth.of(2026, 10);

    @BeforeEach
    void clean() {
        notifications.deleteAll();
        expenseRepo.deleteAll();
        incomeRepo.deleteAll();
        savingRepo.deleteAll();
        billEntryRepo.deleteAll();
        templateRepo.deleteAll();
        budgetRepo.deleteAll();
        repaymentRepo.deleteAll();
        loanRepo.deleteAll();
        potRepo.deleteAll();
        categoryRepo.deleteAll();
        commercial = catalog.createPot(new PotReq("Commercial", bd("50000"), true, 1));
        peoples = catalog.createPot(new PotReq("Peoples", bd("20000"), true, 2));
        transport = catalog.createCategory(new CategoryReq("Transport", true, 1));
        groceries = catalog.createCategory(new CategoryReq("Groceries", true, 2));
    }

    static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    void expense(String date, String desc, String amt, Pot pot, Category cat) {
        expenseService.create(new ExpenseReq(LocalDate.parse(date), desc, bd(amt), pot.id, cat.id));
    }

    @Test
    void monthTotalsAreCalculatedFromEntries() {
        money.createIncome(new IncomeReq(LocalDate.of(2026, 11, 1), IncomeType.SALARY, "Salary", bd("200000"), null));
        money.createIncome(new IncomeReq(LocalDate.of(2026, 11, 10), IncomeType.OTHER, "Freelance", bd("15000.50"), null));
        bills.createTemplate(new BillTemplateReq("Rent", bd("60000"), true, 1));
        bills.createTemplate(new BillTemplateReq("SLT", bd("5000"), true, 2));
        money.createSaving(new SavingReq("2026-11", bd("10000"), null));
        expense("2026-11-02", "car fuel", "8000", commercial, transport);
        expense("2026-11-05", "vegetables", "3500.25", peoples, groceries);
        expense("2026-12-01", "next month, must be ignored", "999", peoples, groceries);

        // mark Rent paid
        BillView rent = bills.list(NOV).stream().filter(b -> b.name().equals("Rent")).findFirst().orElseThrow();
        bills.update(rent.id(), new BillUpdateReq(null, null, BillStatus.PAID, LocalDate.of(2026, 11, 3)));

        MonthReport r = reports.month(NOV);
        assertThat(r.income()).isEqualByComparingTo("215000.50");
        assertThat(r.salary()).isEqualByComparingTo("200000");
        assertThat(r.otherIncome()).isEqualByComparingTo("15000.50");
        assertThat(r.billsTotal()).isEqualByComparingTo("65000");
        assertThat(r.billsPaid()).isEqualByComparingTo("60000");
        assertThat(r.billsPending()).isEqualByComparingTo("5000");
        assertThat(r.spending()).isEqualByComparingTo("11500.25");
        assertThat(r.savings()).isEqualByComparingTo("10000");
        // income - bills - spending - savings
        assertThat(r.moneyLeft()).isEqualByComparingTo("128500.25");
        // planning view: Bal 1 = income - bills; unallocated = Bal 1 - savings - pot budgets (50000 + 20000 defaults)
        assertThat(r.balanceAfterBills()).isEqualByComparingTo("150000.50");
        assertThat(r.unallocated()).isEqualByComparingTo("70000.50");
        assertThat(r.pendingBills()).extracting(BillView::name).containsExactly("SLT");
    }

    @Test
    void editingAnExpenseChangesTheTotalsWithNothingStored() {
        expense("2026-11-02", "fuel", "1000", commercial, transport);
        ExpenseView e = expenseService.recent(1).get(0);
        assertThat(reports.month(NOV).spending()).isEqualByComparingTo("1000");
        expenseService.update(e.id(), new ExpenseReq(e.date(), e.description(), bd("1500"), commercial.id, transport.id));
        assertThat(reports.month(NOV).spending()).isEqualByComparingTo("1500");
        expenseService.delete(e.id());
        assertThat(reports.month(NOV).spending()).isEqualByComparingTo("0");
    }

    @Test
    void potBudgetVersusActualAndOverFlag() {
        catalog.setBudget(new BudgetReq("2026-11", commercial.id, bd("10000")));
        expense("2026-11-02", "a", "7000", commercial, transport);
        expense("2026-11-03", "b", "4000", commercial, transport); // 11000 > 10000
        expense("2026-11-03", "c", "5000", peoples, groceries);    // default budget 20000

        MonthReport r = reports.month(NOV);
        PotLine c = r.pots().stream().filter(p -> p.name().equals("Commercial")).findFirst().orElseThrow();
        PotLine p = r.pots().stream().filter(x -> x.name().equals("Peoples")).findFirst().orElseThrow();
        assertThat(c.budget()).isEqualByComparingTo("10000");
        assertThat(c.spent()).isEqualByComparingTo("11000");
        assertThat(c.remaining()).isEqualByComparingTo("-1000");
        assertThat(c.over()).isTrue();
        assertThat(p.budget()).isEqualByComparingTo("20000");
        assertThat(p.remaining()).isEqualByComparingTo("15000");
        assertThat(p.over()).isFalse();
        assertThat(r.budgetTotal()).isEqualByComparingTo("30000");
    }

    @Test
    void spendingExactlyOnBudgetIsNotOver() {
        catalog.setBudget(new BudgetReq("2026-11", commercial.id, bd("5000")));
        expense("2026-11-02", "a", "5000", commercial, transport);
        assertThat(reports.month(NOV).pots().get(0).over()).isFalse();
    }

    @Test
    void categoryComparisonWithPreviousMonth() {
        expense("2026-10-05", "fuel", "5000", commercial, transport);
        expense("2026-10-06", "food", "4000", commercial, groceries);
        expense("2026-11-05", "fuel", "7000", commercial, transport);
        expense("2026-11-06", "food", "1000", commercial, groceries);

        MonthReport r = reports.month(NOV);
        CategoryLine t = r.categories().stream().filter(c -> c.name().equals("Transport")).findFirst().orElseThrow();
        CategoryLine g = r.categories().stream().filter(c -> c.name().equals("Groceries")).findFirst().orElseThrow();
        assertThat(t.trend()).isEqualTo("up");
        assertThat(t.change()).isEqualByComparingTo("2000");
        assertThat(g.trend()).isEqualTo("down");
        assertThat(g.change()).isEqualByComparingTo("-3000");
        assertThat(r.previousSpending()).isEqualByComparingTo("9000");
        assertThat(r.previousYm()).isEqualTo("2026-10");
        assertThat(r.categories().get(0).name()).isEqualTo("Transport"); // biggest first
    }

    @Test
    void top10ExpensesAreSortedAndLimited() {
        for (int i = 1; i <= 12; i++) expense("2026-11-" + String.format("%02d", i), "item " + i, String.valueOf(i * 100), commercial, transport);
        var top = reports.month(NOV).topExpenses();
        assertThat(top).hasSize(10);
        assertThat(top.get(0).amount()).isEqualByComparingTo("1200");
        assertThat(top.get(9).amount()).isEqualByComparingTo("300");
    }

    @Test
    void yearViewHasTwelveMonthsAndFlagsOverBudgetMonths() {
        catalog.setBudget(new BudgetReq("2026-03", commercial.id, bd("1000")));
        expense("2026-03-05", "a", "1500", commercial, transport);   // over in March
        expense("2026-06-05", "b", "900", commercial, transport);    // within default 50000
        money.createIncome(new IncomeReq(LocalDate.of(2026, 3, 1), IncomeType.SALARY, null, bd("100000"), null));
        money.createSaving(new SavingReq("2026-06", bd("2500"), null));

        YearReport y = reports.year(2026);
        assertThat(y.months()).hasSize(12);
        assertThat(y.overBudgetMonths()).containsExactly("2026-03");
        assertThat(y.months().get(2).overPots()).containsExactly("Commercial");
        assertThat(y.totals().spending()).isEqualByComparingTo("2400");
        assertThat(y.totals().income()).isEqualByComparingTo("100000");
        assertThat(y.totals().savings()).isEqualByComparingTo("2500");
        assertThat(y.totals().left()).isEqualByComparingTo("95100"); // 100000 - 2400 - 2500
        // the year row for a month equals that month's own report
        assertThat(y.months().get(2).spending()).isEqualByComparingTo(reports.month(YearMonth.of(2026, 3)).spending());
    }

    @Test
    void loansBalancePerPersonAndSettle() {
        LoanView l1 = loans.create(new LoanReq("Nimal", LoanDirection.LENT, bd("10000"), LocalDate.of(2026, 10, 1), null));
        loans.create(new LoanReq("nimal ", LoanDirection.BORROWED, bd("2000"), LocalDate.of(2026, 10, 5), null));
        loans.addRepayment(l1.id(), new RepaymentReq(LocalDate.of(2026, 10, 20), bd("4000"), null));

        LoanBalance b = loans.balances(true).get(0);
        assertThat(loans.balances(true)).hasSize(1); // Nimal and "nimal " are the same person
        assertThat(b.lent()).isEqualByComparingTo("6000");
        assertThat(b.borrowed()).isEqualByComparingTo("2000");
        assertThat(b.net()).isEqualByComparingTo("4000");

        assertThatThrownBy(() -> loans.addRepayment(l1.id(), new RepaymentReq(LocalDate.of(2026, 10, 21), bd("7000"), null)))
                .isInstanceOf(ApiException.class);
        LoanView settled = loans.addRepayment(l1.id(), new RepaymentReq(LocalDate.of(2026, 10, 25), bd("6000"), null));
        assertThat(settled.status()).isEqualTo("SETTLED");
        assertThat(settled.balance()).isEqualByComparingTo("0");
        assertThat(reports.month(NOV).openLoans()).hasSize(1);
        assertThat(reports.month(NOV).openLoans().get(0).net()).isEqualByComparingTo("-2000");
    }

    @Test
    void copyLastMonthCopiesBudgetsAndPendingBillAmounts() {
        BillTemplate rent = bills.createTemplate(new BillTemplateReq("Rent", bd("60000"), true, 1));
        catalog.setBudget(new BudgetReq("2026-10", commercial.id, bd("42000")));
        // October bill entry with an edited amount
        BillEntry octRent = new BillEntry();
        octRent.householdId = households.id();
        octRent.templateId = rent.id;
        octRent.name = "Rent";
        octRent.month = "2026-10";
        octRent.amount = bd("65000");
        billEntryRepo.save(octRent);

        catalog.copyLastMonth(NOV);
        assertThat(catalog.effectiveBudgets(NOV).get(commercial.id)).isEqualByComparingTo("42000");
        assertThat(bills.list(NOV)).hasSize(1);
        assertThat(bills.list(NOV).get(0).amount()).isEqualByComparingTo("65000");
        // running it again does not duplicate
        catalog.copyLastMonth(NOV);
        assertThat(bills.list(NOV)).hasSize(1);
    }

    @Test
    void amountsCannotBeNegativeOrImportedNegative() {
        ImportResult res = imports.importCsv("date,description,amount,pot,category\n2026-11-01,refund,-500,Commercial,Transport\n");
        assertThat(res.imported()).isZero();
        assertThat(res.skipped()).isEqualTo(1);
        assertThat(res.errors().get(0)).contains("negative");
    }

    @Test
    void importHandlesSheetStyleCsvAndSkipsDuplicates() {
        String csv = "Date,Description,Amount,Pot,Category\n"
                + "5/11/2026,\"Lunch, office\",\"Rs 1,250.50\",Peoples,Groceries\n"
                + "2026-11-06,Fuel,8000,Commercial,Transport\n"
                + "2026-11-06,Fuel,8000,Commercial,Transport\n"      // duplicate in the same file
                + "2026-11-07,Gift,500,NewPot,Gifts\n"               // creates pot + category
                + "not-a-date,Bad,100,Commercial,Transport\n";
        ImportResult res = imports.importCsv(csv);
        assertThat(res.imported()).isEqualTo(3);
        assertThat(res.duplicates()).isEqualTo(1);
        assertThat(res.skipped()).isEqualTo(1);
        assertThat(reports.month(NOV).spending()).isEqualByComparingTo("9750.50");
        assertThat(catalog.pots()).extracting(p -> p.name).contains("NewPot");
        // importing the same file again adds nothing
        assertThat(imports.importCsv(csv).imported()).isZero();
    }

    @Test
    void exportRoundTripsThroughImport() {
        expense("2026-11-02", "tea, biscuits", "350", peoples, groceries);
        String csv = exports.export(NOV.atDay(1), NOV.atEndOfMonth(), true);
        assertThat(csv).contains("\"tea, biscuits\"");
        expenseRepo.deleteAll();
        assertThat(imports.importCsv(csv).imported()).isEqualTo(1);
        assertThat(reports.month(NOV).spending()).isEqualByComparingTo("350");
    }

    @Test
    void xlsxWorkbookHasOneTabPerMonthWithCalculatedTotals() throws Exception {
        money.createIncome(new IncomeReq(LocalDate.of(2026, 11, 1), IncomeType.SALARY, "Salary", bd("259000"), null));
        bills.createTemplate(new BillTemplateReq("Rent", bd("60000"), true, 1));
        expense("2026-11-02", "R&D <fuel>", "3000", commercial, transport);
        expense("2026-10-02", "oct fuel", "500", commercial, transport);

        byte[] xlsx = exports.workbook(java.util.List.of(OCT, NOV));
        java.util.Map<String, String> files = new java.util.HashMap<>();
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(xlsx))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                files.put(e.getName(), new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        assertThat(files.keySet()).contains("[Content_Types].xml", "xl/workbook.xml", "xl/styles.xml",
                "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml");
        assertThat(files.get("xl/workbook.xml")).contains("October 2026").contains("November 2026");
        String nov = files.get("xl/worksheets/sheet2.xml");
        assertThat(nov).contains("259000.00");            // total income
        assertThat(nov).contains("Bal 1 (income - bills)");
        assertThat(nov).contains("199000.00");            // Bal 1 = 259000 - 60000
        assertThat(nov).contains("R&amp;D &lt;fuel&gt;"); // text is XML-escaped
        assertThat(files.get("xl/worksheets/sheet1.xml")).contains("oct fuel").doesNotContain("R&amp;D");
        assertThat(exports.monthsWithData(2026)).containsExactly(OCT, NOV);
    }

    @Test
    void categorySuggestionLearnsFromPastDescriptions() {
        expense("2026-11-02", "car fuel", "8000", commercial, transport);
        assertThat(expenseService.suggest("Car fuel again").orElseThrow().name()).isEqualTo("Transport");
        assertThat(expenseService.suggest("petrol").orElseThrow().name()).isEqualTo("Transport"); // keyword fallback
        assertThat(expenseService.suggest("zzzz")).isEmpty();
    }

    @Test
    void monthEndReminderListsPendingBillsOncePerMonth() {
        bills.createTemplate(new BillTemplateReq("Rent", bd("60000"), true, 1));
        assertThat(reminder.create(NOV)).isTrue();
        assertThat(reminder.create(NOV)).isFalse();
        var n = notifications.findByHouseholdIdOrderByCreatedAtDesc(households.id());
        assertThat(n).hasSize(1);
        assertThat(n.get(0).title).isEqualTo("Month-end report ready");
        assertThat(n.get(0).body).contains("Rent").contains("Rs 60,000");
    }

    /** "Today" is fixed inside November 2026 so the current-month rules are deterministic. */
    @org.springframework.boot.test.context.TestConfiguration
    static class FixedClock {
        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        java.time.Clock testClock() {
            return java.time.Clock.fixed(java.time.Instant.parse("2026-11-15T06:00:00Z"), java.time.ZoneId.of("Asia/Colombo"));
        }
    }
}
