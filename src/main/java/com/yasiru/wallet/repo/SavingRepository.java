package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.Saving;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SavingRepository extends JpaRepository<Saving, Long> {
    List<Saving> findByHouseholdIdAndMonthOrderByIdAsc(Long householdId, String month);
    List<Saving> findByHouseholdIdAndMonthInOrderByIdAsc(Long householdId, Collection<String> months);
}
