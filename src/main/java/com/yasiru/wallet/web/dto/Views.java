package com.yasiru.wallet.web.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Response shapes. Every total here is computed from entries on the server. */
public final class Views {
    private Views() {}

    public record ExpenseView(Long id, LocalDate date, String description, BigDecimal amount,
                              Long potId, String potName, Long categoryId, String categoryName) {}

    public record BillView(Long id, Long templateId, String name, String month, BigDecimal amount,
                           String status, LocalDate paidDate) {}

    public record PotLine(Long potId, String name, BigDecimal budget, BigDecimal spent, BigDecimal remaining,
                          boolean over) {}

    public record CategoryLine(Long categoryId, String name, BigDecimal amount, BigDecimal previous,
                               BigDecimal change, String trend) {}

    /** net &gt; 0: they owe you; net &lt; 0: you owe them. Outstanding balances only. */
    public record LoanBalance(String person, BigDecimal lent, BigDecimal borrowed, BigDecimal net) {}

    public record MonthReport(String ym, String previousYm,
                              BigDecimal income, BigDecimal salary, BigDecimal otherIncome,
                              BigDecimal billsTotal, BigDecimal billsPaid, BigDecimal billsPending,
                              BigDecimal spending, BigDecimal savings, BigDecimal budgetTotal, BigDecimal moneyLeft,
                              BigDecimal balanceAfterBills, BigDecimal unallocated,
                              BigDecimal previousSpending,
                              List<PotLine> pots, List<CategoryLine> categories,
                              List<ExpenseView> topExpenses, List<BillView> pendingBills,
                              List<LoanBalance> openLoans) {}

    public record YearRow(String ym, BigDecimal income, BigDecimal bills, BigDecimal spending, BigDecimal savings,
                          BigDecimal budget, BigDecimal left, boolean overBudget, List<String> overPots) {}

    public record YearReport(int year, List<YearRow> months, YearRow totals, List<String> overBudgetMonths) {}

    public record RepaymentView(Long id, Long loanId, LocalDate date, BigDecimal amount, String note) {}

    public record LoanView(Long id, String person, String direction, BigDecimal amount, LocalDate date, String note,
                           String status, BigDecimal repaid, BigDecimal balance, List<RepaymentView> repayments) {}

    public record LoanSummary(List<LoanBalance> people, List<LoanView> loans) {}

    public record CategorySuggestion(Long categoryId, String name) {}

    public record ImportResult(int imported, int duplicates, int skipped, List<String> errors) {}
}
