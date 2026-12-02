package com.yasiru.wallet.web;

import com.yasiru.wallet.service.ApiException;
import com.yasiru.wallet.service.ExportService;
import com.yasiru.wallet.service.GoogleSheetsService;
import com.yasiru.wallet.service.Money;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Push months into the household's Google Sheet (one "Wallet YYYY-MM" tab per month). */
@RestController
@RequestMapping("/api/sheets")
public class SheetsController {
    private final GoogleSheetsService sheets;
    private final ExportService exports;

    public SheetsController(GoogleSheetsService sheets, ExportService exports) {
        this.sheets = sheets;
        this.exports = exports;
    }

    @GetMapping("/status")
    public GoogleSheetsService.Status status() {
        return sheets.status();
    }

    /** ?ym=2026-12 for one month, or ?y=2026 for every month of the year that has data. */
    @PostMapping("/sync")
    public Map<String, Object> sync(@RequestParam(required = false) String ym, @RequestParam(required = false) Integer y) {
        List<YearMonth> months;
        if (ym != null) months = List.of(Money.parseMonth(ym));
        else if (y != null && y >= 2000 && y <= 2200) months = exports.monthsWithData(y);
        else throw ApiException.badRequest("Give ym=2026-12 or y=2026");
        List<String> tabs = sheets.sync(months);
        return Map.of("tabs", tabs, "url", sheets.status().sheetUrl());
    }
}
