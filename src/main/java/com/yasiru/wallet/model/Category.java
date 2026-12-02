package com.yasiru.wallet.model;

import jakarta.persistence.*;

@Entity
@Table(name = "wallet_category")
public class Category extends HouseholdOwned {
    @Column(nullable = false)
    public String name;
    public int sortOrder;
    public boolean active = true;
}
