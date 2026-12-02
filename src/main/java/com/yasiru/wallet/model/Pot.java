package com.yasiru.wallet.model;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "wallet_pot")
public class Pot extends HouseholdOwned {
    @Column(nullable = false)
    public String name;
    public int sortOrder;
    public boolean active = true;
    /** Budget used for months that have no explicit PotBudget row. */
    @Column(nullable = false, precision = 14, scale = 2)
    public BigDecimal defaultBudget = BigDecimal.ZERO;
}
