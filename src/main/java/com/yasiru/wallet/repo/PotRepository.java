package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.Pot;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PotRepository extends JpaRepository<Pot, Long> {
    List<Pot> findByHouseholdIdOrderBySortOrderAscIdAsc(Long householdId);
}
