package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.Income;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IncomeRepository extends JpaRepository<Income, Long> {
    List<Income> findByHouseholdIdAndDateBetweenOrderByDateAscIdAsc(Long householdId, LocalDate from, LocalDate to);
}
