package com.yasiru.wallet.service;

import com.yasiru.wallet.model.Loan;
import com.yasiru.wallet.model.LoanDirection;
import com.yasiru.wallet.model.LoanRepayment;
import com.yasiru.wallet.model.LoanStatus;
import com.yasiru.wallet.repo.LoanRepaymentRepository;
import com.yasiru.wallet.repo.LoanRepository;
import com.yasiru.wallet.web.dto.Dtos.LoanReq;
import com.yasiru.wallet.web.dto.Dtos.RepaymentReq;
import com.yasiru.wallet.web.dto.Views.LoanBalance;
import com.yasiru.wallet.web.dto.Views.LoanSummary;
import com.yasiru.wallet.web.dto.Views.LoanView;
import com.yasiru.wallet.web.dto.Views.RepaymentView;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Money lent / borrowed. Balances are always derived: loan amount minus repayments. */
@Service
public class LoanService {
    private final Households households;
    private final LoanRepository loans;
    private final LoanRepaymentRepository repayments;

    public LoanService(Households households, LoanRepository loans, LoanRepaymentRepository repayments) {
        this.households = households;
        this.loans = loans;
        this.repayments = repayments;
    }

    public LoanSummary summary() {
        return new LoanSummary(balances(false), views());
    }

    public List<LoanView> views() {
        Long h = households.id();
        Map<Long, List<LoanRepayment>> byLoan = new LinkedHashMap<>();
        for (LoanRepayment r : repayments.findByHouseholdIdOrderByDateAscIdAsc(h)) {
            byLoan.computeIfAbsent(r.loanId, k -> new ArrayList<>()).add(r);
        }
        return loans.findByHouseholdIdOrderByDateDescIdDesc(h).stream()
                .map(l -> view(l, byLoan.getOrDefault(l.id, List.of()))).toList();
    }

    /** Per person: outstanding lent, outstanding borrowed, net (positive = they owe you). */
    public List<LoanBalance> balances(boolean onlyOutstanding) {
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, BigDecimal> lent = new LinkedHashMap<>();
        Map<String, BigDecimal> borrowed = new LinkedHashMap<>();
        for (LoanView v : views()) {
            String key = v.person().trim().toLowerCase(Locale.ROOT);
            names.putIfAbsent(key, v.person().trim());
            lent.putIfAbsent(key, BigDecimal.ZERO);
            borrowed.putIfAbsent(key, BigDecimal.ZERO);
            if (v.direction().equals(LoanDirection.LENT.name())) lent.merge(key, v.balance(), BigDecimal::add);
            else borrowed.merge(key, v.balance(), BigDecimal::add);
        }
        List<LoanBalance> out = new ArrayList<>();
        for (String key : names.keySet()) {
            BigDecimal l = Money.scale(lent.get(key));
            BigDecimal b = Money.scale(borrowed.get(key));
            if (onlyOutstanding && l.signum() == 0 && b.signum() == 0) continue;
            out.add(new LoanBalance(names.get(key), l, b, Money.scale(l.subtract(b))));
        }
        return out;
    }

    public LoanView create(LoanReq r) {
        Loan l = new Loan();
        l.householdId = households.id();
        return view(save(l, r), List.of());
    }

    @Transactional
    public LoanView update(Long id, LoanReq r) {
        Loan l = loan(id);
        List<LoanRepayment> reps = repayments.findByLoanIdOrderByDateAscIdAsc(id);
        BigDecimal repaid = Money.sum(reps, x -> x.amount);
        if (Money.scale(r.amount()).compareTo(repaid) < 0) {
            throw ApiException.badRequest("Amount cannot be less than what has already been repaid (" + Money.rs(repaid) + ")");
        }
        return view(save(l, r), reps);
    }

    @Transactional
    public void delete(Long id) {
        Loan l = loan(id);
        repayments.deleteByLoanId(id);
        loans.delete(l);
    }

    @Transactional
    public LoanView addRepayment(Long loanId, RepaymentReq r) {
        Loan l = loan(loanId);
        List<LoanRepayment> reps = new ArrayList<>(repayments.findByLoanIdOrderByDateAscIdAsc(loanId));
        BigDecimal amount = Money.scale(r.amount());
        if (amount.signum() <= 0) throw ApiException.badRequest("Repayment must be more than zero");
        BigDecimal balance = l.amount.subtract(Money.sum(reps, x -> x.amount));
        if (amount.compareTo(balance) > 0) {
            throw ApiException.badRequest("Repayment is more than the balance (" + Money.rs(balance) + ")");
        }
        LoanRepayment rep = new LoanRepayment();
        rep.householdId = households.id();
        rep.loanId = loanId;
        rep.date = r.date();
        rep.amount = amount;
        rep.note = r.note();
        reps.add(repayments.save(rep));
        return view(refreshStatus(l, reps), reps);
    }

    @Transactional
    public LoanView deleteRepayment(Long repaymentId) {
        LoanRepayment rep = repayments.findById(repaymentId).orElseThrow(() -> ApiException.notFound("Repayment"));
        if (!rep.householdId.equals(households.id())) throw ApiException.notFound("Repayment");
        Loan l = loan(rep.loanId);
        repayments.delete(rep);
        List<LoanRepayment> reps = repayments.findByLoanIdOrderByDateAscIdAsc(l.id);
        return view(refreshStatus(l, reps), reps);
    }

    private Loan save(Loan l, LoanReq r) {
        l.person = r.person().trim();
        l.direction = r.direction();
        l.amount = Money.scale(r.amount());
        l.date = r.date();
        l.note = r.note();
        loans.save(l);
        return refreshStatus(l, l.id == null ? List.of() : repayments.findByLoanIdOrderByDateAscIdAsc(l.id));
    }

    private Loan refreshStatus(Loan l, List<LoanRepayment> reps) {
        BigDecimal balance = l.amount.subtract(Money.sum(reps, x -> x.amount));
        l.status = balance.signum() <= 0 ? LoanStatus.SETTLED : LoanStatus.OPEN;
        return loans.save(l);
    }

    private Loan loan(Long id) {
        Loan l = loans.findById(id).orElseThrow(() -> ApiException.notFound("Loan"));
        if (!l.householdId.equals(households.id())) throw ApiException.notFound("Loan");
        return l;
    }

    private LoanView view(Loan l, List<LoanRepayment> reps) {
        BigDecimal repaid = Money.sum(reps, x -> x.amount);
        return new LoanView(l.id, l.person, l.direction.name(), l.amount, l.date, l.note, l.status.name(),
                repaid, Money.scale(l.amount.subtract(repaid)),
                reps.stream().map(x -> new RepaymentView(x.id, x.loanId, x.date, x.amount, x.note)).toList());
    }
}
