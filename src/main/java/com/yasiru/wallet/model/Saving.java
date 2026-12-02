package com.yasiru.wallet.model;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "wallet_saving", indexes = @Index(columnList = "householdId,ym"))
public class Saving extends HouseholdOwned {
    @Column(name = "ym", nullable = false, length = 7)
    public String month;
    @Column(nullable = false, precision = 14, scale = 2)
    public BigDecimal amount;
    public String note;
}
