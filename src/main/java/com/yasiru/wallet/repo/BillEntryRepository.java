package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.BillEntry;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BillEntryRepository extends JpaRepository<BillEntry, Long> {
    List<BillEntry> findByHouseholdIdAndMonthOrderByIdAsc(Long householdId, String month);
    List<BillEntry> findByHouseholdIdAndMonthInOrderByIdAsc(Long householdId, Collection<String> months);
}
