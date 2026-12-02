package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.PotBudget;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PotBudgetRepository extends JpaRepository<PotBudget, Long> {
    List<PotBudget> findByHouseholdIdAndMonth(Long householdId, String month);
    Optional<PotBudget> findByHouseholdIdAndPotIdAndMonth(Long householdId, Long potId, String month);
    void deleteByPotId(Long potId);
}
