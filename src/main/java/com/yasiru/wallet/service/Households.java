package com.yasiru.wallet.service;

import com.yasiru.wallet.model.Household;
import com.yasiru.wallet.repo.HouseholdRepository;
import org.springframework.stereotype.Service;

/** Wallet runs one household; every record still carries its household id. */
@Service
public class Households {
    private final HouseholdRepository repo;
    private volatile Long cached;

    public Households(HouseholdRepository repo) {
        this.repo = repo;
    }

    public Long id() {
        Long c = cached;
        if (c != null) return c;
        synchronized (this) {
            if (cached == null) {
                cached = repo.findAll().stream().findFirst().map(h -> h.id).orElseGet(() -> {
                    Household h = new Household();
                    h.name = "My household";
                    return repo.save(h).id;
                });
            }
            return cached;
        }
    }

    /** Test support. */
    public synchronized void reset() {
        cached = null;
    }
}
