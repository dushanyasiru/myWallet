package com.yasiru.wallet.web;

import com.yasiru.wallet.model.BillTemplate;
import com.yasiru.wallet.service.BillService;
import com.yasiru.wallet.service.Money;
import com.yasiru.wallet.web.dto.Dtos.BillCreateReq;
import com.yasiru.wallet.web.dto.Dtos.BillTemplateReq;
import com.yasiru.wallet.web.dto.Dtos.BillUpdateReq;
import com.yasiru.wallet.web.dto.Views.BillView;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class BillController {
    private final BillService bills;

    public BillController(BillService bills) {
        this.bills = bills;
    }

    @GetMapping("/bills")
    public List<BillView> list(@RequestParam String ym) {
        return bills.list(Money.parseMonth(ym));
    }

    @PostMapping("/bills")
    public BillView create(@Valid @RequestBody BillCreateReq r) {
        return bills.create(r);
    }

    /** Edit amount and/or mark PAID (with paid date) or PENDING. */
    @PutMapping("/bills/{id}")
    public BillView update(@PathVariable Long id, @Valid @RequestBody BillUpdateReq r) {
        return bills.update(id, r);
    }

    @DeleteMapping("/bills/{id}")
    public void delete(@PathVariable Long id) {
        bills.delete(id);
    }

    @GetMapping("/bill-templates")
    public List<BillTemplate> templates() {
        return bills.templates();
    }

    @GetMapping("/bill-templates/total")
    public java.util.Map<String, java.math.BigDecimal> templatesTotal() {
        return java.util.Map.of("total", bills.templatesTotal());
    }

    @PostMapping("/bill-templates")
    public BillTemplate createTemplate(@Valid @RequestBody BillTemplateReq r) {
        return bills.createTemplate(r);
    }

    @PutMapping("/bill-templates/{id}")
    public BillTemplate updateTemplate(@PathVariable Long id, @Valid @RequestBody BillTemplateReq r) {
        return bills.updateTemplate(id, r);
    }

    @DeleteMapping("/bill-templates/{id}")
    public void deleteTemplate(@PathVariable Long id) {
        bills.deleteTemplate(id);
    }
}
