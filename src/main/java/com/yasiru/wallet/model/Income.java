package com.yasiru.wallet.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "wallet_income", indexes = @Index(columnList = "householdId,date"))
public class Income extends HouseholdOwned {
    @Column(nullable = false)
    public LocalDate date;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public IncomeType type = IncomeType.SALARY;
    public String source;
    @Column(nullable = false, precision = 14, scale = 2)
    public BigDecimal amount;
    public String note;
}
