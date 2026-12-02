package com.yasiru.wallet.repo;

import com.yasiru.wallet.model.Expense;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ExpenseRepository extends JpaRepository<Expense, Long> {

    List<Expense> findByHouseholdIdOrderByDateDescIdDesc(Long householdId, Pageable page);

    List<Expense> findByHouseholdIdAndDateBetweenOrderByDateAscIdAsc(Long householdId, LocalDate from, LocalDate to);

    List<Expense> findByHouseholdIdAndDateBetweenOrderByAmountDescIdAsc(Long householdId, LocalDate from, LocalDate to, Pageable page);

    boolean existsByHouseholdIdAndDateAndDescriptionAndAmountAndPotId(Long householdId, LocalDate date, String description,
                                                                      java.math.BigDecimal amount, Long potId);

    long countByHouseholdIdAndPotId(Long householdId, Long potId);

    long countByHouseholdIdAndCategoryId(Long householdId, Long categoryId);

    /** [potId, sum] */
    @Query("select e.potId, sum(e.amount) from Expense e where e.householdId = ?1 and e.date between ?2 and ?3 group by e.potId")
    List<Object[]> sumByPot(Long householdId, LocalDate from, LocalDate to);

    /** [categoryId, sum] */
    @Query("select e.categoryId, sum(e.amount) from Expense e where e.householdId = ?1 and e.date between ?2 and ?3 group by e.categoryId")
    List<Object[]> sumByCategory(Long householdId, LocalDate from, LocalDate to);

    /** [categoryId, count] for past descriptions containing the pattern (already lower-cased with %). */
    @Query("select e.categoryId, count(e) from Expense e where e.householdId = ?1 and lower(e.description) like ?2 group by e.categoryId")
    List<Object[]> categoryCountsForDescription(Long householdId, String likePattern);
}
