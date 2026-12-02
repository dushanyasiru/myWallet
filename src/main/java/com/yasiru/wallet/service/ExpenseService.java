package com.yasiru.wallet.service;

import com.yasiru.wallet.model.Category;
import com.yasiru.wallet.model.Expense;
import com.yasiru.wallet.model.Pot;
import com.yasiru.wallet.repo.ExpenseRepository;
import com.yasiru.wallet.web.dto.Dtos.ExpenseReq;
import com.yasiru.wallet.web.dto.Views.CategorySuggestion;
import com.yasiru.wallet.web.dto.Views.ExpenseView;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

@Service
public class ExpenseService {
    /** Used only when past descriptions give no hint. Keys are category names (case-insensitive). */
    private static final Map<String, List<String>> KEYWORDS = Map.of(
            "transport", List.of("fuel", "petrol", "diesel", "bus", "train", "uber", "pickme", "taxi", "parking", "toll", "tuk"),
            "groceries", List.of("grocery", "groceries", "vegetable", "vegetables", "rice", "keells", "cargills", "supermarket", "fruit", "egg", "eggs"),
            "baby", List.of("baby", "diaper", "diapers", "nappy", "formula", "pampers"),
            "eating out & snacks", List.of("lunch", "dinner", "breakfast", "kottu", "restaurant", "cafe", "tea", "snack", "snacks", "pizza", "burger", "coffee"),
            "health", List.of("medicine", "pharmacy", "doctor", "hospital", "clinic", "channel"),
            "home", List.of("repair", "gas", "cleaning", "furniture", "plumber"),
            "pet", List.of("dog", "cat", "vet", "pet"),
            "personal & clothes", List.of("shirt", "clothes", "salon", "haircut", "shoes", "dress"),
            "outings", List.of("movie", "trip", "outing", "cinema", "beach"),
            "business/promo", List.of("promo", "ad", "ads", "boost", "facebook", "marketing"));

    private final Households households;
    private final ExpenseRepository expenses;
    private final CatalogService catalog;

    public ExpenseService(Households households, ExpenseRepository expenses, CatalogService catalog) {
        this.households = households;
        this.expenses = expenses;
        this.catalog = catalog;
    }

    public List<ExpenseView> recent(int n) {
        return views(expenses.findByHouseholdIdOrderByDateDescIdDesc(households.id(), PageRequest.of(0, Math.max(1, Math.min(n, 200)))));
    }

    public List<ExpenseView> forMonth(YearMonth ym) {
        return views(expenses.findByHouseholdIdAndDateBetweenOrderByDateAscIdAsc(households.id(), ym.atDay(1), ym.atEndOfMonth()));
    }

    public ExpenseView create(ExpenseReq r) {
        Expense e = new Expense();
        e.householdId = households.id();
        return view(save(e, r));
    }

    public ExpenseView update(Long id, ExpenseReq r) {
        return view(save(find(id), r));
    }

    public void delete(Long id) {
        expenses.delete(find(id));
    }

    private Expense save(Expense e, ExpenseReq r) {
        Pot p = catalog.pot(r.potId());
        Category c = catalog.category(r.categoryId());
        e.date = r.date();
        e.description = r.description().trim();
        e.amount = Money.scale(r.amount());
        e.potId = p.id;
        e.categoryId = c.id;
        return expenses.save(e);
    }

    private Expense find(Long id) {
        Expense e = expenses.findById(id).orElseThrow(() -> ApiException.notFound("Expense"));
        if (!e.householdId.equals(households.id())) throw ApiException.notFound("Expense");
        return e;
    }

    // ---- views ----
    public List<ExpenseView> views(List<Expense> list) {
        Map<Long, String> pots = catalog.pots().stream().collect(Collectors.toMap(p -> p.id, p -> p.name));
        Map<Long, String> cats = catalog.categories().stream().collect(Collectors.toMap(c -> c.id, c -> c.name));
        return list.stream().map(e -> new ExpenseView(e.id, e.date, e.description, e.amount,
                e.potId, pots.getOrDefault(e.potId, "?"), e.categoryId, cats.getOrDefault(e.categoryId, "?"))).toList();
    }

    private ExpenseView view(Expense e) {
        return views(List.of(e)).get(0);
    }

    // ---- category suggestion ----
    /** Most frequent category among past expenses whose description shares a word; falls back to a keyword list. */
    public Optional<CategorySuggestion> suggest(String description) {
        if (description == null || description.isBlank()) return Optional.empty();
        List<String> words = java.util.Arrays.stream(description.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
                .filter(w -> w.length() >= 3).distinct().limit(6).toList();
        Map<Long, Long> score = new HashMap<>();
        List<Category> cats = catalog.categories().stream().filter(c -> c.active).toList();
        Map<Long, Category> byId = cats.stream().collect(Collectors.toMap(c -> c.id, Function.identity()));
        for (String w : words) {
            for (Object[] row : expenses.categoryCountsForDescription(households.id(), "%" + w + "%")) {
                score.merge((Long) row[0], (Long) row[1], Long::sum);
            }
        }
        Optional<Long> best = score.entrySet().stream().filter(e -> byId.containsKey(e.getKey()))
                .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey);
        if (best.isPresent()) {
            Category c = byId.get(best.get());
            return Optional.of(new CategorySuggestion(c.id, c.name));
        }
        Map<String, Category> byName = new LinkedHashMap<>();
        cats.forEach(c -> byName.put(c.name.toLowerCase(Locale.ROOT), c));
        for (Map.Entry<String, List<String>> k : KEYWORDS.entrySet()) {
            Category c = byName.get(k.getKey());
            if (c != null && words.stream().anyMatch(k.getValue()::contains)) {
                return Optional.of(new CategorySuggestion(c.id, c.name));
            }
        }
        return Optional.empty();
    }
}
