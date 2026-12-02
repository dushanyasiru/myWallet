package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.Loan;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LoanRepository extends JpaRepository<Loan, Long> {
    List<Loan> findByHouseholdIdOrderByDateDescIdDesc(Long householdId);
}
