package com.yasiru.wallet.model;

import jakarta.persistence.*;

/** Base for every record: each row belongs to a household. */
@MappedSuperclass
public abstract class HouseholdOwned {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(nullable = false)
    public Long householdId;
}
