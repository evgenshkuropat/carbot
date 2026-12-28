package com.yourapp.carbot.bot;

import com.yourapp.carbot.service.TelegramDeliveryService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;

@Service
public class TrialSurvey {
    private final JdbcTemplate db;
    private final TelegramDeliveryService telegram;
    private final boolean bankAvailable;

    public TrialSurvey(JdbcTemplate db, TelegramDeliveryService telegram, BankPayments bank,
                       @Value("${premium.bank.enabled:true}") boolean bankEnabled) {
        this.db = db;
        this.telegram = telegram;
        this.bankAvailable = bankEnabled && !bank.methods().isEmpty();
    }

    private record Recipient(long chat, String lang, OffsetDateTime until) {}

    @Scheduled(scheduler = "trialScheduler", initialDelay = 10000, fixedDelay = 30000)
    public void run() {
        runWithClock(java.time.Clock.systemUTC());
    }

    void runAt(OffsetDateTime now) {
        runWithClock(java.time.Clock.fixed(now.toInstant(), ZoneOffset.UTC));
    }

    private void runWithClock(java.time.Clock clock) {
        var now = OffsetDateTime.now(clock);
        // Allow delivery retries without sending a stale offer just before the exit survey.
        sendDue("expiry", now, now.minusHours(20), now, clock);
        sendDue("benefit", now, now, now.plusDays(1), clock);
        sendDue("reason", now, now.minusDays(2), now.minusDays(1), clock);
    }

    private void sendDue(String question, OffsetDateTime now, OffsetDateTime after, OffsetDateTime through, java.time.Clock clock) {
        var retry = now.minusHours(1);
        var recipients = db.query("""
                SELECT p.chat_id, COALESCE(NULLIF(f.language_code,''),'cs'),p.premium_until
                FROM premium_access p JOIN telegram_subscribers s ON s.chat_id=p.chat_id
                LEFT JOIN user_filters f ON f.chat_id=p.chat_id AND f.filter_slot=1
                LEFT JOIN premium_surveys q ON q.chat_id=p.chat_id AND q.question=?
                WHERE p.chat_id>0 AND NOT s.notifications_paused AND p.is_trial
                  AND p.trial_started_at IS NOT NULL AND p.premium_until>? AND p.premium_until<=?
                  AND (q.chat_id IS NULL OR (q.sent_at IS NULL AND q.attempts<3 AND q.attempted_at<?))
                  AND NOT EXISTS (SELECT 1 FROM premium_bank_requests b WHERE b.chat_id=p.chat_id AND b.status='PENDING')
                  AND NOT EXISTS (SELECT 1 FROM premium_star_payments x WHERE x.chat_id=p.chat_id
                                  AND x.granted_until IS NULL AND x.refunded_at IS NULL)
                ORDER BY p.premium_until LIMIT 50
                """, (r,i) -> new Recipient(r.getLong(1),r.getString(2),r.getObject(3,OffsetDateTime.class)),
                question, after, through, retry);
        for (var user : recipients) {
            try {
                if (!claim(user.chat(), question, now, retry)) continue;
                if (question.equals("expiry") ? sendExpiry(user) : sendSurvey(user, question)) {
                    db.update("UPDATE premium_surveys SET sent_at=?, click_tracked=? WHERE chat_id=? AND question=?",
                            OffsetDateTime.now(clock), question.equals("expiry"), user.chat(), question);
                }
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(getClass()).warn("Trial message delivery failed: {}", question, e);
            }
        }
    }

    private boolean sendExpiry(Recipient user) {
        String lang = user.lang();
        String intro = switch (lang) {
            case "ru" -> """
                    💎 Пробный период Premium завершился

                    Спасибо, что попробовали AutoCZ Premium! ❤️
                    Бот остаётся бесплатным с одним фильтром — №1.

                    Продлите Premium, чтобы снова пользоваться всеми возможностями:""";
            case "uk" -> """
                    💎 Ваш пробний період Premium завершився

                    Дякуємо, що спробували AutoCZ Premium! ❤️
                    Ви й надалі можете користуватися ботом безкоштовно з одним фільтром — №1.

                    Продовжте Premium, щоб знову користуватися всіма можливостями:""";
            case "cs" -> """
                    💎 Zkušební doba Premium skončila

                    Děkujeme, že jste vyzkoušeli AutoCZ Premium! ❤️
                    Bota můžete dál používat zdarma s jedním filtrem (č. 1).

                    Obnovte si Premium a získejte zpět všechny výhody:""";
            default -> """
                    💎 Your Premium trial has ended

                    Thanks for trying AutoCZ Premium! ❤️
                    You can keep using the bot for free with filter #1.

                    Renew Premium to get these benefits back:""";
        };
        String text = intro + "\n\n" + PremiumAccess.benefits(lang) + "\n\n💳 " + PremiumAccess.price(lang, bankAvailable)
                + BotActions.label(lang, " за 30 дней", " за 30 днів", " na 30 dní", " for 30 days");
        String renew = "💎 " + BotActions.label(lang, "Продлить Premium", "Продовжити Premium", "Obnovit Premium", "Renew Premium");
        return telegram.sendText(user.chat(), text,
                BotActions.append(PremiumAccess.button(renew, "premium:renew_expiry"), BotActions.home(lang)));
    }

    private boolean sendSurvey(Recipient user, String question) {
        String[] choices = options(question, user.lang());
        var rows = new ArrayList<InlineKeyboardRow>();
        for (int i=0; i<choices.length; i++) {
            rows.addAll(PremiumAccess.button(choices[i], "survey:" + question + ":" + i).getKeyboard());
        }
        rows.add(BotActions.row(PremiumAccess.BUTTON, "filter_premium"));
        String text = prompt(question, user.lang());
        if (question.equals("benefit")) {
            text += "\n\n📅 " + BotActions.label(user.lang(), "Доступ до ", "Доступ до ", "Přístup do ", "Access until ")
                    + PremiumAccess.DATE.format(user.until()) + "\n" + BotActions.label(user.lang(),
                    "Без автопродления. Затем останется фильтр №1.", "Без автопродовження. Далі діятиме фільтр №1.",
                    "Bez automatického prodloužení. Poté zůstane filtr č. 1.", "No automatic renewal. Only filter #1 stays active afterwards.");
        }
        return telegram.sendText(user.chat(), text, InlineKeyboardMarkup.builder().keyboard(rows).build());
    }

    private boolean claim(long chat, String question, OffsetDateTime now, OffsetDateTime retry) {
        if (db.update("""
                UPDATE premium_surveys SET attempts=attempts+1, attempted_at=?
                WHERE chat_id=? AND question=? AND sent_at IS NULL AND attempts<3 AND attempted_at<?
                """, now, chat, question, retry) == 1) return true;
        try {
            db.update("INSERT INTO premium_surveys(chat_id,question,attempted_at) VALUES(?,?,?)", chat, question, now);
            return true;
        } catch (DuplicateKeyException alreadyClaimed) {
            return false;
        }
    }

    void answer(long chat, String data, String lang) {
        if (!data.matches("survey:(benefit|reason):[0-4]")) return;
        String[] parts = data.split(":");
        if (db.update("""
                UPDATE premium_surveys SET answer=?, answered_at=CURRENT_TIMESTAMP
                WHERE chat_id=? AND question=? AND sent_at IS NOT NULL AND answer IS NULL
                """, Integer.parseInt(parts[2]), chat, parts[1]) == 1) {
            telegram.sendText(chat, switch (lang) {
                case "ru" -> "Спасибо! Ваш ответ поможет улучшить Premium.";
                case "uk" -> "Дякуємо! Ваша відповідь допоможе покращити Premium.";
                case "cs" -> "Děkujeme! Vaše odpověď nám pomůže vylepšit Premium.";
                default -> "Thanks for helping us improve Premium!";
            }, null);
        }
    }

    private static String prompt(String question, String lang) {
        boolean benefit = question.equals("benefit");
        return "💎 " + switch (lang) {
            case "ru" -> benefit ? "Идёт последний день пробного периода. Что было полезнее всего?"
                    : "Пробный Premium завершён. Почему вы решили не продлевать доступ?";
            case "uk" -> benefit ? "Триває останній день пробного періоду. Що було найкориснішим?"
                    : "Пробний Premium завершено. Чому ви вирішили не продовжувати доступ?";
            case "cs" -> benefit ? "Zkušební doba brzy skončí. Co vám nejvíc pomohlo?"
                    : "Zkušební Premium skončilo. Proč jste si přístup neprodloužili?";
            default -> benefit ? "Your Premium trial ends soon. What helped you most?"
                    : "Your Premium trial has ended. Why did you decide not to renew?";
        };
    }

    static String[] options(String question, String lang) {
        if (question.equals("benefit")) return switch (lang) {
            case "ru" -> new String[]{"Дополнительные фильтры","Уведомления о снижении цен","Подбор авто","История цен","Ничего полезного"};
            case "uk" -> new String[]{"Додаткові фільтри","Сповіщення про зниження цін","Підбір авто","Історія цін","Нічого корисного"};
            case "cs" -> new String[]{"Další filtry","Upozornění na pokles ceny","Výběr auta","Historie cen","Nic užitečného"};
            default -> new String[]{"Extra filters","Price drop alerts","Car selection","Price history","Nothing useful"};
        };
        return switch (lang) {
            case "ru" -> new String[]{"Слишком дорого","Уже купил авто","Мало подходящих авто","Не хватает функций","Другая причина"};
            case "uk" -> new String[]{"Задорого","Вже купив авто","Мало відповідних авто","Бракує функцій","Інша причина"};
            case "cs" -> new String[]{"Příliš drahé","Auto už mám","Málo vhodných aut","Chybí mi funkce","Jiný důvod"};
            default -> new String[]{"Too expensive","Already bought a car","Too few matches","Missing features","Other reason"};
        };
    }
}
