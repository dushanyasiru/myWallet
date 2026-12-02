package com.yasiru.wallet.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "wallet_bill_entry", uniqueConstraints = @UniqueConstraint(columnNames = {"templateId", "ym"}),
        indexes = @Index(columnList = "householdId,ym"))
public class BillEntry extends HouseholdOwned {
    /** null for one-off bills added by hand. */
    public Long templateId;
    @Column(nullable = false)
    public String name;
    @Column(name = "ym", nullable = false, length = 7)
    public String month;
    @Column(nullable = false, precision = 14, scale = 2)
    public BigDecimal amount = BigDecimal.ZERO;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public BillStatus status = BillStatus.PENDING;
    public LocalDate paidDate;
}
