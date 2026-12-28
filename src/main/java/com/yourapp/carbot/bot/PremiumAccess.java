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

import static com.yourapp.carbot.bot.BotActions.label;

@Component
public class PremiumAccess {
    static final String MENU = "💎 AutoCZ Premium";
    static final String BUTTON = "💎 Premium";
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm z")
            .withZone(ZoneId.of("Europe/Prague"));
    private final JdbcTemplate db;
    private final TelegramDeliveryService telegram;

    public PremiumAccess(JdbcTemplate db, TelegramDeliveryService telegram) {
        this.db = db;
        this.telegram = telegram;
    }

    static String price(String lang, boolean bankEnabled) {
        return (bankEnabled ? "99 Kč " + label(lang, "или", "або", "nebo", "or") + " " : "") + StarPayments.PRICE + " ⭐";
    }

    static String benefits(String lang) {
        return switch (lang) {
            case "ru" -> """
                    🔍 До 5 независимых поисков вместо одного. Сравнивайте марки, города и бюджеты.
                    📉 Следите за историей цен в избранном.
                    🔔 Узнавайте, когда продавец снижает цену.
                    🚗 Получите помощь с выбором авто под ваши задачи.""";
            case "uk" -> """
                    🔍 До 5 пошуків одночасно замість одного. Порівнюйте марки, міста й бюджети.
                    📉 Переглядайте історію цін в обраному.
                    🔔 Дізнавайтеся, коли продавець знижує ціну.
                    🚗 Отримайте допомогу з вибором авто для ваших потреб.""";
            case "cs" -> """
                    🔍 Až 5 nezávislých filtrů místo jednoho. Porovnejte značky, města i rozpočty.
                    📉 Sledujte vývoj cen oblíbených aut.
                    🔔 Upozorníme vás na snížení ceny.
                    🚗 Pomůžeme vám vybrat auto podle vašich potřeb.""";
            default -> """
                    🔍 Run up to 5 searches instead of one. Compare brands, cities and budgets.
                    📉 Track price history for saved cars.
                    🔔 Get notified when a seller lowers the price.
                    🚗 Get help choosing a car that fits your needs.""";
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
        show(chat, lang, activate, bankEnabled, false);
    }

    void show(long chat, String lang, boolean activate, boolean bankEnabled, boolean fromAnnouncement) {
        if (!subscriber(chat)) {
            telegram.sendText(chat, MENU, InlineKeyboardMarkup.builder().keyboard(List.of(BotActions.home(lang))).build());
            return;
        }
        Access access = get(chat);
        OffsetDateTime now = OffsetDateTime.now();
        if (activate && access == null) {
            access = new Access(now.plusDays(7), true);
            startTracking(chat);
            db.update("INSERT INTO premium_access(chat_id,trial_started_at,premium_until,is_trial) VALUES (?,?,?,TRUE)",
                    chat, now, access.until());
            if (fromAnnouncement) {
                db.update("""
                        UPDATE premium_announcement_recipients SET direct_trial=TRUE
                        WHERE chat_id=? AND state='SENT' AND trial_offered=TRUE AND clicked_at IS NOT NULL
                        """, chat);
            }
        }
        boolean active = access != null && access.until() != null && access.until().isAfter(now);
        PremiumAccount account = PremiumAccount.load(db, chat, active);
        var rows = new java.util.ArrayList<InlineKeyboardRow>();
        String period = label(lang, "30 дней", "30 днів", "30 dní", "30 days");
        String price = price(lang, bankEnabled);
        String text;
        if (active) {
            String expiry = label(lang, "Действует до ", "Діє до ", "Platí do ", "Valid until ") + DATE.format(access.until());
            text = account.dashboard(lang, access.trial(), expiry, now, access.until());
            rows.add(BotActions.row(CarBotKeyboardFactory.filterMenuLabel(lang), "filter_slots"));
            rows.add(BotActions.row("⭐ " + label(lang, "Избранное и цены", "Обране й ціни", "Oblíbená auta a ceny", "Favorites and prices"), "nav:favorites"));
            if (account.request() == null || account.answered()) rows.add(BotActions.row(CarSelection.menu(lang), "premium:pick"));
        } else {
            text = MENU + "\n\n" + benefits(lang);
            if (access == null) {
                rows.add(BotActions.row("🎁 " + label(lang, "Попробовать бесплатно на 7 дней", "Спробувати 7 днів безкоштовно",
                        "Vyzkoušet na 7 dní zdarma", "Try free for 7 days"), fromAnnouncement ? "premium_launch:trial" : "premium:trial"));
            } else {
                text += "\n\n⏳ " + label(lang, "Срок доступа истёк.", "Термін доступу минув.", "Přístup skončil.", "Your access has expired.");
            }
            text += account.statuses(lang);
            if (account.reviewing()) text += "\n\n" + BankPayments.copy(lang).pending();
        }
        if (!account.reviewing()) {
            text += "\n\n💳 " + price + " · " + period;
            if (!active) text += "\n" + label(lang,
                    "Активация после проверки оплаты. Без автопродления.",
                    "Активація після перевірки оплати. Без автопродовження.",
                    "Aktivace po ověření platby. Bez automatického prodloužení.",
                    "Access starts after payment verification. No automatic renewal.");
            else text += "\n" + label(lang, "Без автопродления.", "Без автопродовження.", "Bez automatického prodloužení.", "No automatic renewal.");
            String pay = access == null ? label(lang, "Оплатить сразу весь период", "Оплатити одразу весь період",
                    "Zaplatit celé období najednou", "Pay for the full period now")
                    : label(lang, "Продлить на 30 дней", "Продовжити на 30 днів", "Prodloužit o 30 dní", "Extend by 30 days");
            rows.add(BotActions.row("💳 " + pay, "premium:pay"));
        } else rows.add(BotActions.row("🔄 " + label(lang, "Обновить статус", "Оновити статус", "Aktualizovat stav", "Refresh status"), "filter_premium"));
        rows.add(BotActions.support(lang));
        telegram.sendText(chat, text, InlineKeyboardMarkup.builder().keyboard(rows).build());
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
