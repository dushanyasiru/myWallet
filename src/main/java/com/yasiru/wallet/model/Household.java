package com.yasiru.wallet.model;

import jakarta.persistence.*;

@Entity
@Table(name = "wallet_household")
public class Household {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(nullable = false)
    public String name;
}
