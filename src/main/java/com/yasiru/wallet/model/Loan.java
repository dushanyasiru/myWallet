package com.yasiru.wallet.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "wallet_loan")
public class Loan extends HouseholdOwned {
    @Column(nullable = false)
    public String person;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public LoanDirection direction;
    @Column(nullable = false, precision = 14, scale = 2)
    public BigDecimal amount;
    @Column(nullable = false)
    public LocalDate date;
    public String note;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public LoanStatus status = LoanStatus.OPEN;
}
