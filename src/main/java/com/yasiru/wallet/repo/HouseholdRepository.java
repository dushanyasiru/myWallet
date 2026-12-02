package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.Household;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HouseholdRepository extends JpaRepository<Household, Long> {
}
