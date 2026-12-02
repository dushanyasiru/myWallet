package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.BillTemplate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BillTemplateRepository extends JpaRepository<BillTemplate, Long> {
    List<BillTemplate> findByHouseholdIdOrderBySortOrderAscIdAsc(Long householdId);
    List<BillTemplate> findByHouseholdIdAndActiveTrueOrderBySortOrderAscIdAsc(Long householdId);
}
