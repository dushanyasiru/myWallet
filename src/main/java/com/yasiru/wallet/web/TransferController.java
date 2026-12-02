package com.yasiru.wallet.web;

import com.yasiru.wallet.service.ApiException;
import com.yasiru.wallet.service.ExportService;
import com.yasiru.wallet.service.ImportService;
import com.yasiru.wallet.service.Money;
import com.yasiru.wallet.web.dto.Views.ImportResult;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** CSV export (month or year) and import. */
@RestController
@RequestMapping("/api")
public class TransferController {
    private final ExportService exports;
    private final ImportService imports;

    public TransferController(ExportService exports, ImportService imports) {
        this.exports = exports;
        this.imports = imports;
    }

    /** /api/export?ym=2026-11 or /api/export?y=2026 ; kind=expenses gives the import layout. */
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) String ym, @RequestParam(required = false) Integer y,
                                         @RequestParam(defaultValue = "all") String kind) {
        LocalDate from, to;
        String name;
        if (ym != null) {
            YearMonth m = Money.parseMonth(ym);
            from = m.atDay(1);
            to = m.atEndOfMonth();
            name = "wallet-" + m;
        } else if (y != null && y >= 2000 && y <= 2200) {
            from = LocalDate.of(y, 1, 1);
            to = LocalDate.of(y, 12, 31);
            name = "wallet-" + y;
        } else {
            throw ApiException.badRequest("Give ym=2026-11 or y=2026");
        }
        boolean expensesOnly = kind.equals("expenses");
        String csv = "﻿" + exports.export(from, to, expensesOnly); // BOM so Excel reads UTF-8
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + (expensesOnly ? "-expenses" : "") + ".csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.getBytes(StandardCharsets.UTF_8));
    }

    /** Excel/Google Sheets workbook, one tab per month: ?ym=2026-11 (one tab) or ?y=2026 (every month with data). */
    @GetMapping("/export/xlsx")
    public ResponseEntity<byte[]> xlsx(@RequestParam(required = false) String ym, @RequestParam(required = false) Integer y) {
        java.util.List<YearMonth> months;
        String name;
        if (ym != null) {
            months = java.util.List.of(Money.parseMonth(ym));
            name = "wallet-" + ym;
        } else if (y != null && y >= 2000 && y <= 2200) {
            months = exports.monthsWithData(y);
            name = "wallet-" + y;
        } else {
            throw ApiException.badRequest("Give ym=2026-11 or y=2026");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + ".xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(exports.workbook(months));
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportResult importCsv(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) throw ApiException.badRequest("Choose a CSV file");
        return imports.importCsv(new String(file.getBytes(), StandardCharsets.UTF_8));
    }
}
