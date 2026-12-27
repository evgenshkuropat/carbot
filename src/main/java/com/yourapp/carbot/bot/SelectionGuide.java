package com.yourapp.carbot.bot;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;

import static com.yourapp.carbot.bot.BotActions.label;

final class SelectionGuide {
    private final String lang;
    private final List<String> questions;
    private final String[] answers;
    private int step;
    private String token;

    SelectionGuide(String lang) {
        this.lang = lang;
        questions = List.of(
                label(lang, "Для чего вам нужна машина?", "Для чого вам потрібне авто?", "K čemu auto potřebujete?", "How will you use the car?"),
                label(lang, "Какой у вас бюджет в Kč?", "Який у вас бюджет у Kč?", "Jaký máte rozpočet v Kč?", "What’s your budget in Kč?"),
                label(lang, "Какой кузов вам подходит?", "Який тип кузова вам підходить?", "Jakou karoserii preferujete?", "What body style do you prefer?"),
                label(lang, "Какие марки или модели вам нравятся?", "Які марки або моделі вам подобаються?", "Jaké značky nebo modely se vám líbí?", "Any preferred makes or models?"),
                label(lang, "Какой год выпуска и пробег вас устроят?", "Який рік випуску та пробіг вам підходять?", "Jaký rok výroby a nájezd vám vyhovují?", "What year and mileage would suit you?"),
                label(lang, "Какое топливо и коробку передач предпочитаете?", "Яке паливо та коробку передач ви оберете?", "Jaké palivo a převodovku preferujete?", "Any fuel or transmission preferences?"),
                label(lang, "Что ещё важно при выборе?", "Що ще важливо для вас?", "Co dalšího je pro vás důležité?", "What else matters to you?"));
        answers = new String[questions.size()];
    }

    boolean reviewing() { return step == answers.length; }

    String summary() {
        return IntStream.range(0, answers.length).filter(i -> answers[i] != null)
                .mapToObj(i -> questions.get(i) + "\n" + answers[i]).collect(Collectors.joining("\n\n"));
    }

    boolean answer(String value) {
        if (reviewing() || value.isBlank()) return false;
        String old = answers[step];
        answers[step] = value;
        if (summary().length() > 2000) {
            answers[step] = old;
            return false;
        }
        step++;
        return true;
    }

    enum Result { SHOW, SEND, CANCEL, STALE }

    Result move(String data) {
        if (token == null || !data.startsWith("guide:" + token + ":")) return Result.STALE;
        String action = data.substring(data.lastIndexOf(':') + 1);
        switch (action) {
            case "back" -> { if (step > 0) step--; }
            case "skip" -> { if (!reviewing()) answers[step++] = null; }
            case "review" -> { if (!summary().isEmpty()) step = answers.length; }
            case "edit" -> step = 0;
            case "keep" -> { if (!reviewing() && answers[step] != null) step++; }
            case "send" -> { if (reviewing() && !summary().isEmpty()) return Result.SEND; }
            case "cancel" -> { return Result.CANCEL; }
            default -> { return Result.STALE; }
        }
        return Result.SHOW;
    }

    String text() {
        String heading = CarSelection.menu(lang) + " · ";
        if (reviewing()) {
            return heading + (summary().isEmpty() ? label(lang, "Добавьте хотя бы одно пожелание.", "Додайте хоча б одне побажання.",
                    "Uveďte alespoň jedno přání.", "Please add at least one preference.") :
                    label(lang, "Проверьте заявку", "Перевірте заявку", "Zkontrolujte žádost", "Review your request") + "\n\n" + summary());
        }
        String hint = label(lang, "Отвечайте своими словами, без личных данных. Любой вопрос можно пропустить.",
                "Відповідайте своїми словами, без особистих даних. Будь-яке запитання можна пропустити.",
                "Odpovězte vlastními slovy bez osobních údajů. Každou otázku můžete přeskočit.",
                "Use your own words, without personal details. You can skip any question.");
        return heading + (step + 1) + "/" + answers.length + "\n\n" + questions.get(step)
                + (answers[step] == null ? "" : "\n" + answers[step]) + "\n\n" + hint;
    }

    InlineKeyboardMarkup keyboard() {
        token = UUID.randomUUID().toString();
        String prefix = "guide:" + token + ":";
        var rows = new ArrayList<InlineKeyboardRow>();
        if (reviewing()) {
            if (!summary().isEmpty()) rows.add(BotActions.row("✅ " + label(lang, "Отправить заявку", "Надіслати заявку", "Odeslat žádost", "Submit request"), prefix + "send"));
            rows.add(BotActions.row("✏️ " + label(lang, "Изменить ответы", "Змінити відповіді", "Upravit odpovědi", "Edit answers"), prefix + "edit"));
        } else {
            if (answers[step] != null) rows.add(BotActions.row(label(lang, "Оставить ответ", "Залишити відповідь", "Ponechat odpověď", "Keep answer"), prefix + "keep"));
            rows.add(BotActions.row("⏭ " + label(lang, "Пропустить", "Пропустити", "Přeskočit", "Skip"), prefix + "skip"));
            if (!summary().isEmpty()) rows.add(BotActions.row("📋 " + label(lang, "Проверить заявку", "Перевірити заявку", "Zkontrolovat žádost", "Review request"), prefix + "review"));
        }
        if (step > 0) rows.add(BotActions.row("⬅️ " + label(lang, "Назад", "Назад", "Zpět", "Back"), prefix + "back"));
        rows.add(BotActions.row(BotActions.cancel(lang), prefix + "cancel"));
        return InlineKeyboardMarkup.builder().keyboard(rows).build();
    }
}
