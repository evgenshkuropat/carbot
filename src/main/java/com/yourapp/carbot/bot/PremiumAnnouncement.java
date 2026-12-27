package com.yourapp.carbot.bot;

import com.yourapp.carbot.service.TelegramDeliveryService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class PremiumAnnouncement {
    private final JdbcTemplate db;
    private final TelegramDeliveryService telegram;
    private final TaskExecutor executor;
    private final AtomicBoolean running = new AtomicBoolean();
    private static final String AUDIENCE = " FROM telegram_subscribers s WHERE s.chat_id>0 AND NOT s.notifications_paused";

    public PremiumAnnouncement(JdbcTemplate db, TelegramDeliveryService telegram,
                               @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.db = db;
        this.telegram = telegram;
        this.executor = executor;
    }

    private static String message(String lang, boolean eligible) {
        return switch (lang) {
            case "ru" -> """
                    💎 В AutoCZ появился Premium!

                    🔎 Ищите авто по 5 независимым фильтрам одновременно.
                    📉 Смотрите историю цен в избранном и получайте уведомления о снижении цены.
                    🚗 Получите помощь с подбором авто под ваш бюджет.
                    """ + (eligible ? "\n🎁 Попробуйте Premium бесплатно на 7 дней. Без автопродления." : "");
            case "uk" -> """
                    💎 В AutoCZ з’явився Premium!

                    🔎 Шукайте авто за 5 незалежними фільтрами одночасно.
                    📉 Переглядайте історію цін в обраному й отримуйте сповіщення про зниження ціни.
                    🚗 Отримайте допомогу з підбором авто під ваш бюджет.
                    """ + (eligible ? "\n🎁 Спробуйте Premium безкоштовно на 7 днів. Без автопродовження." : "");
            case "cs" -> """
                    💎 AutoCZ nově nabízí Premium!

                    🔎 Hledejte auta pomocí 5 nezávislých filtrů najednou.
                    📉 Sledujte historii cen oblíbených aut a dostávejte upozornění na zlevnění.
                    🚗 Pomůžeme vám vybrat auto podle vašeho rozpočtu.
                    """ + (eligible ? "\n🎁 Vyzkoušejte Premium na 7 dní zdarma. Bez automatického prodloužení." : "");
            default -> """
                    💎 Premium is now available in AutoCZ!

                    🔎 Search with up to 5 independent filters at once.
                    📉 Track price history for your favorites and get price drop alerts.
                    🚗 Get help finding a car within your budget.
                    """ + (eligible ? "\n🎁 Try Premium free for 7 days. No automatic renewal." : "");
        };
    }

    void preview(long admin, String lang) {
        if (db.queryForObject("SELECT started_at IS NOT NULL FROM premium_announcement WHERE id=1", Boolean.class)) {
            telegram.sendText(admin, status(), null);
            return;
        }
        int count = db.queryForObject("SELECT COUNT(*)" + AUDIENCE, Integer.class);
        telegram.sendText(admin, "Предпросмотр · получателей сейчас: " + count
                + "\nЯзык сообщения зависит от настроек. Предложение 7 дней увидят только те, кому доступна проба."
                + "\n\n" + message(lang, true) + "\n\nКнопка для получателя: Premium",
                count == 0 ? null : PremiumAccess.button(BotActions.label(lang, "Отправить подписчикам", "Надіслати підписникам", "Odeslat odběratelům", "Send to subscribers"), "premium_launch:send"));
    }

    @Transactional
    public boolean enqueue(long admin) {
        if (db.update("""
                UPDATE premium_announcement SET started_by=?, started_at=CURRENT_TIMESTAMP
                WHERE id=1 AND started_at IS NULL
                """, admin) == 0) return false;
        db.update("INSERT INTO premium_announcement_recipients(chat_id) SELECT s.chat_id" + AUDIENCE);
        return true;
    }

    String status() {
        return db.queryForObject("""
                SELECT COUNT(*),
                    COUNT(CASE WHEN state='SENT' THEN 1 END),
                    COUNT(CASE WHEN state='SKIPPED' THEN 1 END),
                    COUNT(CASE WHEN state='FAILED' THEN 1 END),
                    COUNT(CASE WHEN state='WAITING' THEN 1 END),
                    COUNT(CASE WHEN state IN ('SENDING','UNKNOWN') THEN 1 END)
                FROM premium_announcement_recipients
                """, (r,i) -> "💎 Рассылка Premium · всего " + r.getInt(1)
                + "\nОтправлено: " + r.getInt(2) + "\nПропущено: " + r.getInt(3)
                + "\nОшибок: " + r.getInt(4) + "\nВ очереди: " + r.getInt(5)
                + "\nНет подтверждения доставки: " + r.getInt(6));
    }

    // Also resume queued recipients after a restart. Never replay an ambiguous Telegram send.
    @Scheduled(initialDelay = 30000, fixedDelay = 60000)
    public void dispatch() {
        if (!running.compareAndSet(false, true)) return;
        try {
            executor.execute(() -> {
                try { drain(); }
                finally { running.set(false); }
            });
        } catch (RuntimeException e) {
            running.set(false);
            throw e;
        }
    }

    private void drain() {
        var admins = db.queryForList("""
                SELECT started_by FROM premium_announcement WHERE id=1 AND started_at IS NOT NULL AND finished_at IS NULL
                """, Long.class);
        if (admins.isEmpty()) return;
        db.update("""
                UPDATE premium_announcement_recipients SET state='UNKNOWN'
                WHERE state='SENDING' AND attempted_at<?
                """, java.time.OffsetDateTime.now().minusMinutes(15));
        while (!Thread.currentThread().isInterrupted()) {
            var chats = db.queryForList("""
                    SELECT chat_id FROM premium_announcement_recipients WHERE state='WAITING' ORDER BY chat_id LIMIT 50
                    """, Long.class);
            if (chats.isEmpty()) break;
            for (long chat : chats) {
                if (db.update("""
                        UPDATE premium_announcement_recipients SET state='SENDING', attempted_at=CURRENT_TIMESTAMP
                        WHERE chat_id=? AND state='WAITING'
                        """, chat) == 0) continue;
                record Offer(String language, boolean eligible) {}
                var offers = db.query("""
                        SELECT COALESCE(NULLIF(f.language_code,''),'cs'), p.chat_id IS NULL
                        FROM telegram_subscribers s
                        LEFT JOIN user_filters f ON f.chat_id=s.chat_id AND f.filter_slot=1
                        LEFT JOIN premium_access p ON p.chat_id=s.chat_id
                        WHERE s.chat_id=? AND NOT s.notifications_paused
                        """, (r,i) -> new Offer(r.getString(1), r.getBoolean(2)), chat);
                if (offers.isEmpty()) {
                    db.update("UPDATE premium_announcement_recipients SET state='SKIPPED' WHERE chat_id=?", chat);
                    continue;
                }
                var offer = offers.get(0);
                boolean sent = telegram.sendText(chat, message(offer.language(), offer.eligible()),
                        PremiumAccess.button(PremiumAccess.BUTTON, "premium_launch:open"));
                if (sent) {
                    db.update("""
                            UPDATE premium_announcement_recipients
                            SET state='SENT',sent_at=CURRENT_TIMESTAMP,trial_offered=? WHERE chat_id=?
                            """, offer.eligible(), chat);
                } else db.update("UPDATE premium_announcement_recipients SET state='FAILED' WHERE chat_id=?", chat);
                try { Thread.sleep(200); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        if (db.update("""
                UPDATE premium_announcement SET finished_at=CURRENT_TIMESTAMP WHERE id=1 AND finished_at IS NULL
                AND NOT EXISTS (SELECT 1 FROM premium_announcement_recipients WHERE state IN ('WAITING','SENDING'))
                """) == 1) telegram.sendText(admins.get(0), status(), null);
    }
}
