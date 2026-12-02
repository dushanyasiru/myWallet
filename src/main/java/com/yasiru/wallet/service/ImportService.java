package com.yasiru.wallet.service;

import com.yasiru.wallet.model.Category;
import com.yasiru.wallet.model.Expense;
import com.yasiru.wallet.model.Pot;
import com.yasiru.wallet.repo.ExpenseRepository;
import com.yasiru.wallet.web.dto.Dtos.CategoryReq;
import com.yasiru.wallet.web.dto.Dtos.PotReq;
import com.yasiru.wallet.web.dto.Views.ImportResult;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.stereotype.Service;

/** Imports expenses from CSV: date, description, amount, pot, category (header row optional). */
@Service
public class ImportService {
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("d/M/uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d-M-uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d.M.uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("uuuu/M/d", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.ENGLISH));

    private final Households households;
    private final ExpenseRepository expenses;
    private final CatalogService catalog;

    public ImportService(Households households, ExpenseRepository expenses, CatalogService catalog) {
        this.households = households;
        this.expenses = expenses;
        this.catalog = catalog;
    }

    public ImportResult importCsv(String csv) {
        List<List<String>> rows = parse(csv);
        List<String> errors = new ArrayList<>();
        int imported = 0, duplicates = 0, skipped = 0;
        if (rows.isEmpty()) return new ImportResult(0, 0, 0, List.of("The file is empty"));

        // column positions, from the header when there is one
        int cDate = 0, cDesc = 1, cAmt = 2, cPot = 3, cCat = 4, first = 0;
        List<String> head = rows.get(0);
        if (parseDate(cellAt(head, 0)) == null) {
            first = 1;
            List<String> lower = head.stream().map(s -> s.trim().toLowerCase(Locale.ROOT)).toList();
            cDate = idx(lower, "date", cDate);
            cDesc = idx(lower, "description", cDesc);
            cAmt = idx(lower, "amount", cAmt);
            cPot = idx(lower, "pot", cPot);
            cCat = idx(lower, "category", cCat);
        }

        Map<String, Pot> pots = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        catalog.pots().forEach(p -> pots.put(p.name, p));
        Map<String, Category> cats = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        catalog.categories().forEach(c -> cats.put(c.name, c));
        Pot defaultPot = catalog.pots().stream().filter(p -> p.active).findFirst().orElse(null);
        Set<String> seen = new HashSet<>();
        Long h = households.id();
        List<Expense> toSave = new ArrayList<>();

        for (int i = first; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            int line = i + 1;
            if (r.stream().allMatch(String::isBlank)) continue;
            try {
                LocalDate date = parseDate(cellAt(r, cDate));
                if (date == null) throw new IllegalArgumentException("unreadable date '" + cellAt(r, cDate) + "'");
                BigDecimal amount = parseAmount(cellAt(r, cAmt));
                String desc = cellAt(r, cDesc).trim();
                if (desc.isEmpty()) throw new IllegalArgumentException("missing description");

                String potName = cellAt(r, cPot).trim();
                Pot pot = potName.isEmpty() ? defaultPot : pots.get(potName);
                if (pot == null) {
                    if (potName.isEmpty()) throw new IllegalArgumentException("no pot given and no pots exist");
                    pot = catalog.createPot(new PotReq(potName, BigDecimal.ZERO, true, null));
                    pots.put(pot.name, pot);
                }
                String catName = cellAt(r, cCat).trim();
                if (catName.isEmpty()) catName = "Other";
                Category cat = cats.get(catName);
                if (cat == null) {
                    cat = catalog.createCategory(new CategoryReq(catName, true, null));
                    cats.put(cat.name, cat);
                }

                String key = date + "|" + desc.toLowerCase(Locale.ROOT) + "|" + amount + "|" + pot.id;
                boolean dup = !seen.add(key) || expenses.existsByHouseholdIdAndDateAndDescriptionAndAmountAndPotId(h, date, desc, amount, pot.id);
                if (dup) {
                    duplicates++;
                    continue;
                }
                Expense e = new Expense();
                e.householdId = h;
                e.date = date;
                e.description = desc.length() > 255 ? desc.substring(0, 255) : desc;
                e.amount = amount;
                e.potId = pot.id;
                e.categoryId = cat.id;
                toSave.add(e);
                imported++;
            } catch (IllegalArgumentException ex) {
                skipped++;
                if (errors.size() < 50) errors.add("Line " + line + ": " + ex.getMessage());
            }
        }
        expenses.saveAll(toSave);
        return new ImportResult(imported, duplicates, skipped, errors);
    }

    private static int idx(List<String> header, String name, int fallback) {
        int i = header.indexOf(name);
        return i >= 0 ? i : fallback;
    }

    private static String cellAt(List<String> r, int i) {
        return i < r.size() && r.get(i) != null ? r.get(i) : "";
    }

    static LocalDate parseDate(String s) {
        String t = s == null ? "" : s.trim();
        if (t.isEmpty()) return null;
        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                return LocalDate.parse(t, f);
            } catch (DateTimeParseException ignored) {
                // try the next format
            }
        }
        return null;
    }

    static BigDecimal parseAmount(String s) {
        String t = s == null ? "" : s.replaceAll("(?i)rs\\.?|lkr", "").replace(",", "").replace(" ", "").trim();
        if (t.isEmpty()) throw new IllegalArgumentException("missing amount");
        BigDecimal v;
        try {
            v = new BigDecimal(t);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("unreadable amount '" + s + "'");
        }
        if (v.signum() < 0) throw new IllegalArgumentException("amount cannot be negative");
        if (v.scale() > 2) throw new IllegalArgumentException("amount has more than 2 decimals");
        if (v.precision() - v.scale() > 12) throw new IllegalArgumentException("amount is too large");
        return Money.scale(v);
    }

    /** Minimal RFC 4180 parser: quoted fields, doubled quotes, commas/newlines inside quotes, BOM. */
    static List<List<String>> parse(String text) {
        List<List<String>> rows = new ArrayList<>();
        if (text == null) return rows;
        if (text.startsWith("﻿")) text = text.substring(1);
        List<String> row = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cur.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(cur.toString());
                cur.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                row.add(cur.toString());
                cur.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0 || !row.isEmpty()) {
            row.add(cur.toString());
            rows.add(row);
        }
        return rows;
    }
}
