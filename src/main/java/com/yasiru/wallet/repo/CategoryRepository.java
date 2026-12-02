package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.Category;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CategoryRepository extends JpaRepository<Category, Long> {
    List<Category> findByHouseholdIdOrderBySortOrderAscIdAsc(Long householdId);
}
