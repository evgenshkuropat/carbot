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
    static final String BUTTON = "💎 Premium";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm z")
            .withZone(ZoneId.of("Europe/Prague"));
    private final JdbcTemplate db;
    private final TelegramDeliveryService telegram;

    public PremiumAccess(JdbcTemplate db, TelegramDeliveryService telegram) {
        this.db = db;
        this.telegram = telegram;
    }

    private record Copy(String period, String benefits, String trial, String until, String start,
                        String expired, String payment) {}

    private static Copy copy(String lang) {
        return switch (lang) {
            case "ru" -> new Copy("30 дней", """
                    💎 Экономьте время и деньги при поиске авто

                    ✅ До 5 поисков одновременно вместо одного — для разных марок, городов и бюджетов.
                    📉 История цен в избранном — смотрите, как менялась цена авто.
                    🔔 Уведомления о скидках — сообщим, когда продавец снизит цену.
                    🚗 Помощь с подбором авто под ваш бюджет и пожелания.""",
                    "Пробный доступ", "Действует до ", "🎁 Попробовать бесплатно на 7 дней", "Срок доступа истёк.",
                    "После проверки оплаты добавим 30 дней Premium. Без автопродления.");
            case "uk" -> new Copy("30 днів", """
                    💎 Заощаджуйте час і гроші на пошуку авто

                    ✅ До 5 пошуків одночасно замість одного — для різних марок, міст і бюджетів.
                    📉 Історія цін в обраному — переглядайте, як змінювалася ціна авто.
                    🔔 Сповіщення про знижки — повідомимо, коли продавець знизить ціну.
                    🚗 Допомога з підбором авто за вашим бюджетом і побажаннями.""",
                    "Пробний доступ", "Діє до ", "Спробувати 7 днів безкоштовно", "Термін доступу минув.",
                    "Після перевірки оплати додамо 30 днів Premium. Без автопродовження.");
            case "cs" -> new Copy("30 dní", """
                    💎 Ušetřete čas i peníze při hledání auta

                    ✅ Až 5 hledání najednou místo jednoho — pro různé značky, města a rozpočty.
                    📉 Historie cen — zjistěte, jak se měnily ceny oblíbených aut.
                    🔔 Upozornění na zlevnění — dáme vám vědět, když prodejce sníží cenu.
                    🚗 Pomůžeme vám vybrat auto podle vašich potřeb a rozpočtu.""",
                    "Zkušební přístup", "Platí do ", "🎁 Vyzkoušet na 7 dní zdarma", "Přístup skončil.",
                    "Po ověření platby přidáme 30 dní Premium. Bez automatického prodloužení.");
            default -> new Copy("30 days", """
                    💎 Save time and money on your car search

                    ✅ Run up to 5 searches at once instead of one, each with its own brand, city and budget.
                    📉 Price history — see how prices have changed for your favorites.
                    🔔 Price drop alerts — get notified when a seller lowers the price.
                    🚗 Get help finding a car that fits your needs and budget.""",
                    "Trial", "Valid until ", "🎁 Try free for 7 days", "Your access has expired.",
                    "We’ll add 30 days of Premium after payment verification. No automatic renewal.");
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
        Copy c = copy(lang);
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
        String status;
        var rows = new java.util.ArrayList<InlineKeyboardRow>();
        if (access == null) {
            status = "";
            rows.addAll(button(c.start(), fromAnnouncement ? "premium_launch:trial" : "premium:trial").getKeyboard());
        } else if (access.until() != null && access.until().isAfter(now)) {
            status = (access.trial() ? c.trial() : "Premium") + " · " + c.until() + DATE.format(access.until());
            rows.addAll(button(CarSelection.menu(lang), "premium:pick").getKeyboard());
            rows.addAll(button(CarBotKeyboardFactory.filterMenuLabel(lang), "filter_slots").getKeyboard());
        } else {
            status = c.expired();
        }
        String pay = switch (lang) {
            case "uk" -> "Оплатити одразу весь період";
            case "ru" -> "Оплатить сразу весь период";
            case "cs" -> "Zaplatit celé období najednou";
            default -> "Pay for the full period now";
        };
        rows.addAll(button(pay, "premium:pay").getKeyboard());
        rows.add(BotActions.support(lang));
        var keyboard = InlineKeyboardMarkup.builder().keyboard(rows).build();
        String price = (bankEnabled ? "99 Kč / " : "") + StarPayments.PRICE + " ⭐";
        String heading = "⭐ PREMIUM — " + price + " · " + c.period();
        telegram.sendText(chat, heading + "\n\n" + c.benefits()
                + (status.isEmpty() ? "" : "\n\n" + status)
                + "\n\n" + c.payment(), keyboard);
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
