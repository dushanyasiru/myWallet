package com.yasiru.wallet.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "wallet_notification")
public class Notification extends HouseholdOwned {
    @Column(nullable = false)
    public String type;
    @Column(nullable = false)
    public String title;
    @Column(length = 2000)
    public String body;
    @Column(name = "ym", length = 7)
    public String month;
    @Column(nullable = false)
    public Instant createdAt = Instant.now();
    public Instant readAt;
}
