package com.yasiru.wallet.model;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "wallet_pot_budget", uniqueConstraints = @UniqueConstraint(columnNames = {"potId", "ym"}))
public class PotBudget extends HouseholdOwned {
    @Column(nullable = false)
    public Long potId;
    /** yyyy-MM */
    @Column(name = "ym", nullable = false, length = 7)
    public String month;
    @Column(nullable = false, precision = 14, scale = 2)
    public BigDecimal amount = BigDecimal.ZERO;
}
