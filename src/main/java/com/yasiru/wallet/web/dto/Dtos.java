package com.yasiru.wallet.web.dto;

import com.yasiru.wallet.model.*;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Request bodies. Amounts are validated server-side: never negative, max 2 decimals. */
public final class Dtos {
    private Dtos() {}

    public record ExpenseReq(
            @NotNull LocalDate date,
            @NotBlank @Size(max = 255) String description,
            @NotNull @DecimalMin(value = "0.00", message = "must not be negative") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @NotNull Long potId,
            @NotNull Long categoryId) {}

    public record IncomeReq(
            @NotNull LocalDate date,
            @NotNull IncomeType type,
            @Size(max = 255) String source,
            @NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @Size(max = 255) String note) {}

    public record SavingReq(
            @NotBlank @Pattern(regexp = "\\d{4}-\\d{2}") String month,
            @NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @Size(max = 255) String note) {}

    public record BillCreateReq(
            @NotBlank @Pattern(regexp = "\\d{4}-\\d{2}") String month,
            @NotBlank @Size(max = 255) String name,
            @NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal amount) {}

    public record BillUpdateReq(
            @Size(max = 255) String name,
            @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            BillStatus status,
            LocalDate paidDate) {}

    public record BillTemplateReq(
            @NotBlank @Size(max = 255) String name,
            @NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal defaultAmount,
            Boolean active,
            Integer sortOrder) {}

    public record PotReq(
            @NotBlank @Size(max = 100) String name,
            @NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal defaultBudget,
            Boolean active,
            Integer sortOrder) {}

    public record BudgetReq(
            @NotBlank @Pattern(regexp = "\\d{4}-\\d{2}") String month,
            @NotNull Long potId,
            @NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal amount) {}

    public record CategoryReq(
            @NotBlank @Size(max = 100) String name,
            Boolean active,
            Integer sortOrder) {}

    public record LoanReq(
            @NotBlank @Size(max = 100) String person,
            @NotNull LoanDirection direction,
            @NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @NotNull LocalDate date,
            @Size(max = 255) String note) {}

    public record RepaymentReq(
            @NotNull LocalDate date,
            @NotNull @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @Size(max = 255) String note) {}
}
