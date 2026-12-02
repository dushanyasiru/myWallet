package com.yasiru.wallet.web;

import com.yasiru.wallet.service.Money;
import com.yasiru.wallet.service.ReportService;
import com.yasiru.wallet.web.dto.Views.MonthReport;
import com.yasiru.wallet.web.dto.Views.YearReport;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/reports")
public class ReportController {
    private final ReportService reports;

    public ReportController(ReportService reports) {
        this.reports = reports;
    }

    @GetMapping("/month")
    public MonthReport month(@RequestParam String ym) {
        return reports.month(Money.parseMonth(ym));
    }

    @GetMapping("/year")
    public YearReport year(@RequestParam int y) {
        if (y < 2000 || y > 2200) throw com.yasiru.wallet.service.ApiException.badRequest("Year out of range");
        return reports.year(y);
    }
}
