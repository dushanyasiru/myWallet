package com.yasiru.wallet.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.function.Function;

/** Small helpers for amounts and months. */
public final class Money {
    private Money() {}

    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    public static BigDecimal scale(BigDecimal v) {
        return v == null ? ZERO : v.setScale(2, RoundingMode.HALF_UP);
    }

    public static <T> BigDecimal sum(Collection<T> items, Function<T, BigDecimal> f) {
        BigDecimal t = BigDecimal.ZERO;
        for (T i : items) {
            BigDecimal v = f.apply(i);
            if (v != null) t = t.add(v);
        }
        return scale(t);
    }

    /** "Rs 12,500" (decimals only when needed). */
    public static String rs(BigDecimal v) {
        BigDecimal s = scale(v);
        boolean whole = s.stripTrailingZeros().scale() <= 0;
        return "Rs " + new DecimalFormat(whole ? "#,##0" : "#,##0.00").format(s);
    }

    public static YearMonth parseMonth(String ym) {
        try {
            return YearMonth.parse(ym);
        } catch (DateTimeParseException | NullPointerException e) {
            throw ApiException.badRequest("Month must look like 2026-11");
        }
    }
}
