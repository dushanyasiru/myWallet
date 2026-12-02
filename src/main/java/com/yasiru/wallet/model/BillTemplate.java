package com.yasiru.wallet.model;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "wallet_bill_template")
public class BillTemplate extends HouseholdOwned {
    @Column(nullable = false)
    public String name;
    @Column(nullable = false, precision = 14, scale = 2)
    public BigDecimal defaultAmount = BigDecimal.ZERO;
    public boolean active = true;
    public int sortOrder;
}
