package com.yasiru.wallet.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "wallet_loan_repayment")
public class LoanRepayment extends HouseholdOwned {
    @Column(nullable = false)
    public Long loanId;
    @Column(nullable = false)
    public LocalDate date;
    @Column(nullable = false, precision = 14, scale = 2)
    public BigDecimal amount;
    public String note;
}
