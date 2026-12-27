package com.yourapp.carbot.bot;

import java.util.ArrayList;
import java.util.List;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;

final class BotActions {
    private BotActions() {}

    static String label(String lang, String ru, String uk, String cs, String en) {
        return switch (lang) {
            case "ru" -> ru;
            case "uk" -> uk;
            case "cs" -> cs;
            default -> en;
        };
    }

    static InlineKeyboardRow row(String text, String data) {
        return PremiumAccess.button(text, data).getKeyboard().get(0);
    }

    static InlineKeyboardMarkup append(InlineKeyboardMarkup keyboard, InlineKeyboardRow... extra) {
        var rows = new ArrayList<>(keyboard.getKeyboard());
        rows.addAll(List.of(extra));
        return InlineKeyboardMarkup.builder().keyboard(rows).build();
    }

    static String cancel(String lang) {
        return "❌ " + label(lang, "Отменить", "Скасувати", "Zrušit", "Cancel");
    }

    static String reply(String lang) {
        return "↩️ " + label(lang, "Ответить", "Відповісти", "Odpovědět", "Reply");
    }

    static InlineKeyboardRow support(String lang) {
        return row("💬 " + label(lang, "Помощь с оплатой", "Допомога з оплатою", "Pomoc s platbou", "Payment support"), "nav:paysupport");
    }

    static InlineKeyboardRow home(String lang) {
        return row("🏠 " + label(lang, "Главное меню", "Головне меню", "Hlavní nabídka", "Main menu"), "nav:start");
    }

    static InlineKeyboardRow admin(String lang) {
        return row("🛠 " + label(lang, "Админ-панель", "Адмін-панель", "Správa", "Admin panel"), "nav:admin");
    }

    static InlineKeyboardMarkup dashboard(String lang) {
        return InlineKeyboardMarkup.builder().keyboard(List.of(
            row(label(lang, "🚗 Заявки на подбор", "🚗 Заявки на підбір", "🚗 Žádosti o výběr auta", "🚗 Car requests"), "nav:admin_picks"),
            row(label(lang, "💎 Статистика Premium", "💎 Статистика Premium", "💎 Statistiky Premium", "💎 Premium statistics"), "nav:admin_premium"),
            row(label(lang, "📊 Аналитика и опросы", "📊 Аналітика й опитування", "📊 Analýzy a ankety", "📊 Analytics and surveys"), "nav:admin_premium_stats"),
            row(label(lang, "📣 Рассылка Premium", "📣 Розсилка Premium", "📣 Oznámení Premium", "📣 Premium announcement"), "nav:admin_premium_broadcast"),
            row(label(lang, "⭐ Платежи Stars", "⭐ Платежі Stars", "⭐ Platby Stars", "⭐ Stars payments"), "nav:admin_payments"),
            row(label(lang, "🏦 Проверка переводов", "🏦 Перевірка переказів", "🏦 Ověření převodů", "🏦 Review transfers"), "nav:admin_bank"),
            row(label(lang, "🔑 Управление доступом", "🔑 Керування доступом", "🔑 Správa přístupu", "🔑 Manage access"), "nav:grant"),
            row(label(lang, "📝 Объявления пользователей", "📝 Оголошення користувачів", "📝 Inzeráty uživatelů", "📝 User listings"), "nav:admin_owner_list"),
            row(label(lang, "🧩 Неполные данные", "🧩 Неповні дані", "🧩 Neúplné údaje", "🧩 Incomplete data"), "nav:admin_incomplete"),
            home(lang))).build();
    }

    static InlineKeyboardMarkup listing(String lang, String field, BotStep step) {
        var rows = new ArrayList<InlineKeyboardRow>();
        boolean edit = step == BotStep.SELL_EDIT_VALUE;
        String suffix = ":" + step + ":" + field;
        if ("description".equals(field) || "photo".equals(field)) {
            String title = edit ? label(lang, "Удалить", "Видалити", "Odstranit", "Remove")
                    : label(lang, "Пропустить", "Пропустити", "Přeskočit", "Skip");
            rows.add(row((edit ? "🗑 " : "⏭ ") + title, "listing:skip" + suffix));
        }
        rows.add(row(edit ? label(lang, "Оставить как есть", "Залишити як є", "Ponechat beze změny", "Keep unchanged")
                : cancel(lang), "listing:cancel" + suffix));
        return InlineKeyboardMarkup.builder().keyboard(rows).build();
    }
}
