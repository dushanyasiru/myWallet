package com.yasiru.wallet.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "wallet_expense", indexes = @Index(columnList = "householdId,date"))
public class Expense extends HouseholdOwned {
    @Column(nullable = false)
    public LocalDate date;
    @Column(nullable = false)
    public String description;
    @Column(nullable = false, precision = 14, scale = 2)
    public BigDecimal amount;
    @Column(nullable = false)
    public Long potId;
    @Column(nullable = false)
    public Long categoryId;
}
