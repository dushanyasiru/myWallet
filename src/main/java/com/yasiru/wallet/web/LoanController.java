package com.yasiru.wallet.web;

import com.yasiru.wallet.service.LoanService;
import com.yasiru.wallet.web.dto.Dtos.LoanReq;
import com.yasiru.wallet.web.dto.Dtos.RepaymentReq;
import com.yasiru.wallet.web.dto.Views.LoanSummary;
import com.yasiru.wallet.web.dto.Views.LoanView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/loans")
public class LoanController {
    private final LoanService loans;

    public LoanController(LoanService loans) {
        this.loans = loans;
    }

    /** Per-person balances plus every loan with its repayment history. */
    @GetMapping
    public LoanSummary summary() {
        return loans.summary();
    }

    @PostMapping
    public LoanView create(@Valid @RequestBody LoanReq r) {
        return loans.create(r);
    }

    @PutMapping("/{id}")
    public LoanView update(@PathVariable Long id, @Valid @RequestBody LoanReq r) {
        return loans.update(id, r);
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        loans.delete(id);
    }

    @PostMapping("/{id}/repayments")
    public LoanView addRepayment(@PathVariable Long id, @Valid @RequestBody RepaymentReq r) {
        return loans.addRepayment(id, r);
    }

    @DeleteMapping("/repayments/{repaymentId}")
    public LoanView deleteRepayment(@PathVariable Long repaymentId) {
        return loans.deleteRepayment(repaymentId);
    }
}
