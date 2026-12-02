package com.yasiru.wallet.config;

import com.yasiru.wallet.model.BillTemplate;
import com.yasiru.wallet.model.Category;
import com.yasiru.wallet.model.Household;
import com.yasiru.wallet.model.Pot;
import com.yasiru.wallet.repo.BillTemplateRepository;
import com.yasiru.wallet.repo.CategoryRepository;
import com.yasiru.wallet.repo.HouseholdRepository;
import com.yasiru.wallet.repo.PotRepository;
import java.math.BigDecimal;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** First start only: creates the household with the default pots, categories and bill list. */
@Component
public class DataSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);
    static final List<String> POTS = List.of("Commercial", "Peoples", "Extra");
    static final List<String> CATEGORIES = List.of("Transport", "Groceries", "Baby", "Eating out & snacks", "Family/gifts",
            "Health", "Home", "Pet", "Personal & clothes", "Outings", "Business/promo", "Other");
    static final List<String> BILLS = List.of("Rent", "Loan", "SLT", "Mobitel", "Water", "Electricity", "Netflix", "Apple",
            "AI subscription", "Sofa instalment", "Phone instalment");

    private final HouseholdRepository households;
    private final PotRepository pots;
    private final CategoryRepository categories;
    private final BillTemplateRepository templates;

    public DataSeeder(HouseholdRepository households, PotRepository pots, CategoryRepository categories,
                      BillTemplateRepository templates) {
        this.households = households;
        this.pots = pots;
        this.categories = categories;
        this.templates = templates;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (households.count() > 0) return;
        Household h = new Household();
        h.name = "My household";
        Long id = households.save(h).id;
        int i = 1;
        for (String n : POTS) {
            Pot p = new Pot();
            p.householdId = id;
            p.name = n;
            p.sortOrder = i++;
            pots.save(p);
        }
        i = 1;
        for (String n : CATEGORIES) {
            Category c = new Category();
            c.householdId = id;
            c.name = n;
            c.sortOrder = i++;
            categories.save(c);
        }
        i = 1;
        for (String n : BILLS) {
            BillTemplate t = new BillTemplate();
            t.householdId = id;
            t.name = n;
            t.defaultAmount = BigDecimal.ZERO;
            t.sortOrder = i++;
            templates.save(t);
        }
        log.info("Seeded household with {} pots, {} categories, {} bills", POTS.size(), CATEGORIES.size(), BILLS.size());
    }
}
