package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.LoanRepayment;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LoanRepaymentRepository extends JpaRepository<LoanRepayment, Long> {
    List<LoanRepayment> findByHouseholdIdOrderByDateAscIdAsc(Long householdId);
    List<LoanRepayment> findByLoanIdOrderByDateAscIdAsc(Long loanId);
    void deleteByLoanId(Long loanId);
}
