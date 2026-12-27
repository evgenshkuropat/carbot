package com.yourapp.carbot.bot;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import com.yourapp.carbot.service.TelegramDeliveryService;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Component
public class PremiumAccess {
    static final String MENU = "💎 AutoCZ Premium";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm z")
            .withZone(ZoneId.of("Europe/Prague"));
    private final JdbcTemplate db;
    private final TelegramDeliveryService telegram;

    public PremiumAccess(JdbcTemplate db, TelegramDeliveryService telegram) {
        this.db = db;
        this.telegram = telegram;
    }

    private record Copy(String description, String trial, String until, String start, String expired, String free) {}
    private static Copy copy(String lang) {
        return switch (lang) {
            case "ru" -> new Copy("Персональный подбор с помощью ChatGPT. Администратор пришлёт до 3 вариантов по вашим пожеланиям.",
                    "Пробный доступ", "Действует до ", "🎁 Попробовать бесплатно на 7 дней", "Доступ истёк. Продлите доступ кнопкой ниже.", "Бесплатный тариф");
            case "uk" -> new Copy("Персональний підбір за допомогою ChatGPT. Адміністратор надішле до 3 варіантів за вашими побажаннями.",
                    "Пробний доступ", "Діє до ", "🎁 Спробувати безкоштовно на 7 днів", "Доступ завершено. Продовжте доступ кнопкою нижче.", "Безкоштовний тариф");
            case "cs" -> new Copy("Osobní výběr s pomocí ChatGPT. Správce pošle až 3 návrhy podle vašich požadavků.",
                    "Zkušební přístup", "Platí do ", "🎁 Vyzkoušet na 7 dní zdarma", "Přístup skončil. Prodloužit můžete tlačítkem níže.", "Bezplatný tarif");
            default -> new Copy("Personal car selection with ChatGPT. An admin will send up to 3 recommendations based on your preferences.",
                    "Trial", "Valid until ", "🎁 Try free for 7 days", "Access ended. Use the button below to renew.", "Free plan");
        };
    }

    // Called within CarSelection.handle's transaction. Lock even before the first grant exists.
    boolean subscriber(long chat) {
        return !db.queryForList("SELECT chat_id FROM telegram_subscribers WHERE chat_id=? FOR UPDATE", Long.class, chat).isEmpty();
    }

    boolean activeForUpdate(long chat) {
        return subscriber(chat) && !db.queryForList(
                "SELECT chat_id FROM premium_access WHERE chat_id=? AND premium_until>CURRENT_TIMESTAMP", Long.class, chat).isEmpty();
    }

    private record Access(OffsetDateTime until, boolean trial) {}
    private Access get(long chat) {
        return db.query("SELECT premium_until,is_trial FROM premium_access WHERE chat_id=?",
                (rs, i) -> new Access(rs.getObject(1, OffsetDateTime.class), rs.getBoolean(2)), chat)
                .stream().findFirst().orElse(null);
    }

    void show(long chat, String lang, boolean activate, boolean bankEnabled) {
        if (!subscriber(chat)) {
            telegram.sendText(chat, MENU + "\n/start", null);
            return;
        }
        Copy c = copy(lang);
        Access access = get(chat);
        OffsetDateTime now = OffsetDateTime.now();
        if (activate && access == null) {
            access = new Access(now.plusDays(7), true);
            startTracking(chat);
            db.update("INSERT INTO premium_access(chat_id,trial_started_at,premium_until,is_trial) VALUES (?,?,?,TRUE)",
                    chat, now, access.until());
        }
        String status;
        InlineKeyboardMarkup keyboard = null;
        if (access == null) {
            status = c.free();
            keyboard = button(c.start(), "premium:trial");
        } else if (access.until() != null && access.until().isAfter(now)) {
            status = (access.trial() ? c.trial() : "Premium") + "\n" + c.until() + DATE.format(access.until());
            keyboard = button(CarSelection.menu(lang), "premium:pick");
        } else {
            status = c.expired();
        }
        var rows = new java.util.ArrayList<InlineKeyboardRow>();
        if (keyboard != null) rows.addAll(keyboard.getKeyboard());
        rows.addAll(button(StarPayments.offer(lang), "premium:stars").getKeyboard());
        if (bankEnabled) rows.addAll(button(BankPayments.copy(lang).offer(), "bank:open").getKeyboard());
        keyboard = InlineKeyboardMarkup.builder().keyboard(rows).build();
        String tracking = switch (lang) {
            case "ru" -> "В избранном доступна история цен. Сообщим, когда заметим снижение цены.";
            case "uk" -> "В обраному доступна історія цін. Повідомимо, коли помітимо зниження ціни.";
            case "cs" -> "V oblíbených najdete vývoj ceny. Při zjištění nižší ceny vás upozorníme.";
            default -> "See price history in favorites. We'll notify you when we detect a price drop.";
        };
        String filters = switch (lang) {
            case "ru" -> "До 5 независимых фильтров";
            case "uk" -> "До 5 незалежних фільтрів";
            case "cs" -> "Až 5 nezávislých filtrů";
            default -> "Up to 5 independent filters";
        };
        telegram.sendText(chat, MENU + "\n\n" + status + "\n\n" + c.description() + "\n\n📉 " + tracking
                + "\n\n📋 " + filters + " /filters\n\n" + StarPayments.terms(lang) + "\n/paysupport · ID " + chat, keyboard);
    }

    private void startTracking(long chat) {
        db.update("""
                UPDATE favorite_cars SET tracked_price = (
                    SELECT price_value FROM cars WHERE id = favorite_cars.car_id AND price_value > 0
                ) WHERE chat_id=?
                """, chat);
    }

    static InlineKeyboardMarkup button(String text, String action) {
        var row = new InlineKeyboardRow();
        row.add(InlineKeyboardButton.builder().text(text).callbackData(action).build());
        return InlineKeyboardMarkup.builder().keyboard(List.of(row)).build();
    }

    String grant(long chat, int days) {
        if (!subscriber(chat)) return "Подписчик не найден";
        OffsetDateTime until = extend(chat, days);
        return "Premium · ID " + chat + (until == null ? " · отключён" : " · до " + DATE.format(until));
    }

    OffsetDateTime extend(long chat, int days) {
        Access old = get(chat);
        OffsetDateTime now = OffsetDateTime.now();
        boolean active = old != null && old.until() != null && old.until().isAfter(now);
        if (!active && days > 0) startTracking(chat);
        OffsetDateTime base = active ? old.until() : now;
        OffsetDateTime until = days == 0 ? null : base.plusDays(days);
        if (old != null) {
            db.update("UPDATE premium_access SET premium_until=?,is_trial=FALSE WHERE chat_id=?", until, chat);
        } else if (days > 0) {
            db.update("INSERT INTO premium_access(chat_id,premium_until) VALUES (?,?)", chat, until);
        }
        return until;
    }

    String stats() {
        return db.queryForObject("""
                SELECT COUNT(*) FILTER (WHERE is_trial AND premium_until>CURRENT_TIMESTAMP),
                       COUNT(*) FILTER (WHERE NOT is_trial AND premium_until>CURRENT_TIMESTAMP),
                       COUNT(trial_started_at),
                       COUNT(*) FILTER (WHERE trial_started_at IS NOT NULL AND EXISTS (
                           SELECT 1 FROM car_selection_requests r WHERE r.chat_id=premium_access.chat_id
                           AND r.created_at >= premium_access.trial_started_at)),
                       (SELECT COUNT(*) FROM car_selection_requests WHERE answered_at IS NULL)
                FROM premium_access
                """, (rs, i) -> MENU + "\nАктивных пробных — " + rs.getLong(1)
                + "\nАктивных без пробного периода — " + rs.getLong(2)
                + "\nВсего пробных — " + rs.getLong(3)
                + "\nЗапросили подбор с момента активации пробы — " + rs.getLong(4)
                + "\nОткрытых заявок — " + rs.getLong(5));
    }
}
