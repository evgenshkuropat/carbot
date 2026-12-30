package com.yourapp.carbot.bot;

import com.yourapp.carbot.entity.CarEntity;
import com.yourapp.carbot.entity.TelegramSubscriberEntity;
import com.yourapp.carbot.entity.UserFilterEntity;
import com.yourapp.carbot.i18n.MessageService;
import com.yourapp.carbot.repository.CarRepository;
import com.yourapp.carbot.service.CarBodyType;
import com.yourapp.carbot.service.CarFilterMatcher;
import com.yourapp.carbot.service.CarCardFormatter;
import com.yourapp.carbot.service.AdminDashboardService;
import com.yourapp.carbot.service.FavoriteCarService;
import com.yourapp.carbot.service.FavoritePriceHistory;
import com.yourapp.carbot.service.FilterWorkflowService;
import com.yourapp.carbot.service.ParserRunStatsService;
import com.yourapp.carbot.service.SearchWorkflowService;
import com.yourapp.carbot.service.TelegramSubscriberService;
import com.yourapp.carbot.service.TelegramDeliveryService;
import com.yourapp.carbot.service.NotificationSettingsService;
import com.yourapp.carbot.service.UserFilterService;
import com.yourapp.carbot.service.UserListingService;
import com.yourapp.carbot.service.UserStateService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.longpolling.starter.SpringLongPollingBot;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageReplyMarkup;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.photo.PhotoSize;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class CarTelegramBot implements SpringLongPollingBot, LongPollingSingleThreadUpdateConsumer {

    private static final Logger log = LoggerFactory.getLogger(CarTelegramBot.class);
    private final TelegramClient telegramClient;
    private final BotInputParser botInputParser;
    private final String botToken;

    private final TelegramSubscriberService subscriberService;
    private final NotificationSettingsService notificationSettingsService;
    private final TelegramDeliveryService telegramDeliveryService;
    private final UserStateService userStateService;
    private final UserFilterService userFilterService;
    private final FilterWorkflowService filterWorkflowService;
    private final CarRepository carRepository;
    private final AdminDashboardService adminDashboardService;
    private final CarFilterMatcher carFilterMatcher;
    private final CarCardFormatter carCardFormatter;
    private final FavoriteCarService favoriteCarService;
    private final FavoritePriceHistory priceHistory;
    private final ParserRunStatsService parserRunStatsService;
    private final SearchWorkflowService searchWorkflowService;
    private final UserListingService userListingService;
    private final CarBotKeyboardFactory keyboardFactory;
    private final MessageService messages;
    private final String supportRaiffeisenAccount;

    private final Set<Long> adminChatIds;
    private final CarSelection selection;
    private final StarPayments stars;
    private final BankPayments bank;
    private final PremiumAnalytics analytics;
    private final TrialSurvey survey;
    private final PremiumAnnouncement announcement;
    @Value("${premium.bank.enabled:true}")
    private boolean bankEnabled;

    public CarTelegramBot(
            @Value("${telegram.bot.token}") String botToken,
            TelegramClient telegramClient,
            BotInputParser botInputParser,
            TelegramSubscriberService subscriberService,
            NotificationSettingsService notificationSettingsService,
            TelegramDeliveryService telegramDeliveryService,
            UserStateService userStateService,
            UserFilterService userFilterService,
            FilterWorkflowService filterWorkflowService,
            CarRepository carRepository,
            AdminDashboardService adminDashboardService,
            CarFilterMatcher carFilterMatcher,
            CarCardFormatter carCardFormatter,
            FavoriteCarService favoriteCarService,
            FavoritePriceHistory priceHistory,
            ParserRunStatsService parserRunStatsService,
            SearchWorkflowService searchWorkflowService,
            UserListingService userListingService,
            CarBotKeyboardFactory keyboardFactory,
            CarSelection selection,
            StarPayments stars,
            BankPayments bank,
            PremiumAnalytics analytics,
            TrialSurvey survey,
            PremiumAnnouncement announcement,
            MessageService messages,
            @Value("${support.raiffeisen-account:}") String supportRaiffeisenAccount,
            @Value("${telegram.bot.admin-chat-ids:}") String adminChatIdsRaw
    ) {
        this.botToken = botToken;
        this.telegramClient = telegramClient;
        this.botInputParser = botInputParser;
        this.subscriberService = subscriberService;
        this.notificationSettingsService = notificationSettingsService;
        this.telegramDeliveryService = telegramDeliveryService;
        this.userStateService = userStateService;
        this.userFilterService = userFilterService;
        this.filterWorkflowService = filterWorkflowService;
        this.carRepository = carRepository;
        this.adminDashboardService = adminDashboardService;
        this.carFilterMatcher = carFilterMatcher;
        this.carCardFormatter = carCardFormatter;
        this.favoriteCarService = favoriteCarService;
        this.priceHistory = priceHistory;
        this.parserRunStatsService = parserRunStatsService;
        this.searchWorkflowService = searchWorkflowService;
        this.userListingService = userListingService;
        this.keyboardFactory = keyboardFactory;
        this.selection = selection;
        this.stars = stars;
        this.bank = bank;
        this.analytics = analytics;
        this.survey = survey;
        this.announcement = announcement;
        this.messages = messages;
        this.supportRaiffeisenAccount = supportRaiffeisenAccount;
        this.adminChatIds = parseAdminChatIds(adminChatIdsRaw);
    }

    @Override
    public String getBotToken() {
        return botToken;
    }

    @Override
    public LongPollingUpdateConsumer getUpdatesConsumer() {
        return this;
    }

    @Override
    public void consume(Update update) {
        try {
            if (update.hasMessage()) telegramDeliveryService.onIncomingMessage(update.getMessage().getChatId());
            if (update.getPreCheckoutQuery() != null) {
                var q = update.getPreCheckoutQuery();
                boolean ok = false;
                try {
                    ok = adminChatIds.stream().anyMatch(id -> id > 0)
                            && stars.checkout(q.getFrom().getId(), q.getInvoicePayload(), q.getTotalAmount(), q.getCurrency());
                } catch (RuntimeException e) {
                    log.error("Stars checkout failed type={}", e.getClass().getSimpleName());
                }
                var answer = org.telegram.telegrambots.meta.api.methods.AnswerPreCheckoutQuery.builder()
                        .preCheckoutQueryId(q.getId()).ok(ok);
                if (!ok) answer.errorMessage("⚠️ AutoCZ Premium");
                telegramClient.execute(answer.build());
                return;
            }
            if (update.hasMessage() && (update.getMessage().getSuccessfulPayment() != null
                    || update.getMessage().getRefundedPayment() != null)) {
                var msg = update.getMessage();
                Long chat = msg.getChatId();
                if (chat <= 0) return;
                boolean paid = msg.getSuccessfulPayment() != null;
                boolean changed;
                try {
                    changed = paid ? stars.paid(chat, msg.getSuccessfulPayment()) : stars.refunded(chat, msg.getRefundedPayment());
                } catch (RuntimeException ex) {
                    notifyPaymentAdmins("⚠️ Проверьте транзакцию Stars · ID " + chat + " · update " + update.getUpdateId());
                    paymentMessage(chat, "⚠️ AutoCZ Premium");
                    throw ex;
                }
                if (changed) {
                    if (paid) {
                        stars.pending(chat).forEach(request -> adminChatIds.stream().filter(id -> id > 0)
                                .forEach(id -> sendStarReview(id, request)));
                        paymentMessage(chat, "350 ⭐ · " + BankPayments.copy(lang(chat)).pending());
                        return;
                    }
                    String event = (paid ? "✅" : "↩️") + " AutoCZ Premium · " + StarPayments.PRICE + " ⭐";
                    notifyPaymentAdmins(event + " · ID " + chat);
                    paymentMessage(chat, event);
                    selection.handle(chat, "/premium", lang(chat), adminChatIds);
                }
                return;
            }
            if (update.hasCallbackQuery()) {
                handleCallback(update);
                return;
            }

            if (update.hasMessage() && update.getMessage().hasPhoto()) {
                Long chatId = update.getMessage().getChatId();
                String username = update.getMessage().getFrom() != null
                        ? update.getMessage().getFrom().getUserName()
                        : null;

                BotStep step = userStateService.getStep(chatId);
                if (step == BotStep.SELL_PHOTO) {
                    handleSellPhoto(chatId, username, update.getMessage().getPhoto());
                    return;
                }
                if (step == BotStep.SELL_EDIT_VALUE) {
                    handleListingEditPhoto(chatId, update.getMessage().getPhoto());
                    return;
                }
            }

            if (!update.hasMessage() || !update.getMessage().hasText()) {
                return;
            }

            String text = update.getMessage().getText().trim();
            Long chatId = update.getMessage().getChatId();
            if (text.startsWith("/") || CarSelection.opensPremium(text)) prompts.remove(chatId);
            if (chatId > 0) analytics.record(chatId, PremiumAnalytics.Event.ACTIVE);
            if (userFilterService.restorePrimaryIfExpired(chatId)) {
                searchWorkflowService.stop(chatId);
                filterWorkflowService.finishEditing(chatId);
                BotStep step = userStateService.getStep(chatId);
                if (isEditingStep(step) || step.name().startsWith("WAITING_")) {
                    userStateService.reset(chatId);
                    if (!text.startsWith("/") || text.equals("/skip")) {
                        showFilterSlots(chatId);
                        return;
                    }
                }
            }
            if (chatId > 0 && CarSelection.handles(text)) {
                if (CarSelection.opensPremium(text) || text.startsWith("/premium")) analytics.record(chatId, PremiumAnalytics.Event.OPEN);
                selection.handle(chatId, text, lang(chatId), adminChatIds);
                if (text.equals("/trial")) analytics.record(chatId, PremiumAnalytics.Event.ACTIVE);
                return;
            }

            String username = update.getMessage().getFrom() != null
                    ? update.getMessage().getFrom().getUserName()
                    : null;

            String telegramLanguageCode = update.getMessage().getFrom() != null
                    ? update.getMessage().getFrom().getLanguageCode()
                    : null;

            if (text.startsWith("/")) {
                if (selection.cancelInput(chatId) && text.equals("/cancel")) {
                    selection.handle(chatId, "/premium", lang(chatId), adminChatIds);
                    return;
                }
                handleCommand(chatId, username, telegramLanguageCode, text);
                return;
            }

            if (handleMenuButton(chatId, text)) {
                prompts.remove(chatId);
                selection.cancelInput(chatId);
                return;
            }
            if (chatId > 0 && acceptPrompt(chatId, text)) return;
            if (chatId > 0 && selection.acceptInput(chatId, text, lang(chatId), adminChatIds)) return;

            if (userStateService.getStep(chatId) == BotStep.EDITING_MODEL_QUERY
                    || userStateService.getStep(chatId) == BotStep.WAITING_MODEL_QUERY) {
                handleModelQueryText(chatId, text);
                return;
            }

            if (userStateService.getStep(chatId) == BotStep.SELL_EDIT_VALUE) {
                handleListingEditText(chatId, text);
                return;
            }

            if (isSellStep(userStateService.getStep(chatId))) {
                handleSellText(chatId, username, text);
                return;
            }

            sendMessage(
                    chatId,
                    messages.get(lang(chatId), "command.unknown"),
                    keyboardFactory.mainMenuKeyboard(lang(chatId))
            );

        } catch (Exception e) {
            log.error("Failed to process Telegram update type={}", e.getClass().getSimpleName());
        }
    }

    @org.springframework.scheduling.annotation.Scheduled(initialDelay = 60000, fixedDelay = 3600000)
    public void reconcileStars() {
        if (adminChatIds.stream().noneMatch(id -> id > 0)) return;
        try {
            var changed = new java.util.HashSet<Long>();
            for (int offset = 0; ; offset += 100) {
                var page = telegramClient.execute(org.telegram.telegrambots.meta.api.methods.payments.star
                        .GetStarTransactions.builder().offset(offset).limit(100).build()).getTransactions();
                for (var event : page) {
                    Long chat = stars.reconcile(event);
                    if (chat != null) changed.add(chat);
                }
                if (page.size() < 100) break;
            }
            for (long chat : changed) {
                notifyPaymentAdmins("⚠️ Сверка Stars обновила платежи · ID " + chat);
                stars.pending(chat).forEach(request -> adminChatIds.stream().filter(id -> id > 0)
                        .forEach(id -> sendStarReview(id, request)));
            }
        } catch (Exception e) {
            log.error("Stars reconciliation failed; will retry on next run type={}", e.getClass().getSimpleName());
        }
    }

    private boolean notifyPaymentAdmins(String text) {
        boolean delivered = false;
        for (Long id : adminChatIds) {
            if (id > 0) delivered |= telegramDeliveryService.sendText(id, text, null);
        }
        return delivered;
    }

    private boolean handleMenuButton(Long chatId, String text) {
        String lang = lang(chatId);
        if (text.equals(CarBotKeyboardFactory.filterMenuLabel(lang))) {
            showFilterSlots(chatId);
            return true;
        }

        String normalized = text
                .replace("🔍 ", "")
                .replace("🔎 ", "")
                .replace("⚙️ ", "")
                .replace("📋 ", "")
                .replace("📝 ", "")
                .replace("🆕 ", "")
                .replace("🧰 ", "")
                .replace("⭐ ", "")
                .replace("🌐 ", "")
                .trim();

        if (normalized.equals(messages.get(lang, "menu.search")) || text.equals("/find")) {
            resetActiveInputFlows(chatId);
            handleFind(chatId);
            return true;
        }

        if (normalized.equals(messages.get(lang, "menu.filter")) || text.equals("/filter")) {
            resetActiveInputFlows(chatId);
            startNewFilterSetup(chatId);
            return true;
        }

        if (normalized.equals(messages.get(lang, "menu.myFilter")) || text.equals("/myfilter")) {
            resetActiveInputFlows(chatId);
            showCurrentFilter(chatId);
            return true;
        }

        if (normalized.equals(messages.get(lang, "menu.services")) || normalized.equals(messages.get(lang, "menu.latest")) || text.equals("/services") || text.equals("/latest")) {
            resetActiveInputFlows(chatId);
            showServices(chatId);
            return true;
        }

        if (normalized.equals(messages.get(lang, "menu.favorites")) || text.equals("/favorites")) {
            resetActiveInputFlows(chatId);
            handleFavorites(chatId);
            return true;
        }

        if (isSellMenuText(normalized) || text.equals("/sell")) {
            resetActiveInputFlows(chatId);
            startSellFlowSafely(chatId);
            return true;
        }

        if (isMyCarsMenuText(normalized) || text.equals("/mycars")) {
            resetActiveInputFlows(chatId);
            handleMyCars(chatId);
            return true;
        }

        if (normalized.equals(messages.get(lang, "menu.language")) || text.equals("/language")) {
            resetActiveInputFlows(chatId);
            handleLanguage(chatId);
            return true;
        }

        return false;
    }

    private void resetActiveInputFlows(Long chatId) {
        searchWorkflowService.stop(chatId);
        userListingService.clearDraft(chatId);
        userListingService.clearEditSession(chatId);
        filterWorkflowService.finishEditing(chatId);
        userStateService.reset(chatId);
    }

    private record PendingText(String command, java.time.Instant until, String token) {}
    private final Map<Long, PendingText> prompts = new java.util.concurrent.ConcurrentHashMap<>();

    private void prompt(long chat, String command, String hint) {
        String language = lang(chat);
        var now = java.time.Instant.now();
        prompts.values().removeIf(p -> !p.until().isAfter(now));
        if (telegramDeliveryService.sendText(chat, hint, PremiumAccess.button(BotActions.cancel(language), "nav:close"))) {
            prompts.put(chat, new PendingText(command, now.plusSeconds(1800), null));
        }
    }

    private boolean acceptPrompt(long chat, String text) {
        PendingText p = prompts.remove(chat);
        if (p == null) return false;
        String language = lang(chat);
        if (!p.until().isAfter(java.time.Instant.now()) || p.token() != null || text.isBlank()) {
            sendMessage(chat, BotActions.label(language, "Откройте действие заново.", "Відкрийте дію ще раз.",
                    "Zvolte akci znovu.", "Please choose the action again."));
            return true;
        }
        if (p.command().equals("/paysupport")) {
            if (text.length() > 3500) prompt(chat, p.command(), "⚠️ ≤ 3500");
            else handleCommand(chat, null, language, "/paysupport " + text);
            return true;
        }
        if (!isAdmin(chat)) return true;
        boolean grant = p.command().equals("/admin_premium");
        if (grant && (!text.matches("[1-9][0-9]{0,17} +[0-9]{1,4}") || Integer.parseInt(text.split(" +")[1]) > 3650)) {
            promptGrant(chat);
            return true;
        }
        if (text.length() > 3900) {
            prompt(chat, p.command(), "⚠️ ≤ 3900");
            return true;
        }
        String token = java.util.UUID.randomUUID().toString();
        String title = grant ? "Premium · ID " + text.replaceFirst(" +", " · ") + " " +
                BotActions.label(language, "дн.", "дн.", "dní", "days")
                : (p.command().startsWith("/admin_reply") ? "🚗 № " : "💬 ID ") + p.command().split(" ")[1] + "\n" + text;
        var keyboard = PremiumAccess.button("✅ " + BotActions.label(language, "Подтвердить", "Підтвердити", "Potvrdit", "Confirm"), "nav:confirm:" + token);
        if (telegramDeliveryService.sendText(chat, title, BotActions.append(keyboard, BotActions.row(BotActions.cancel(language), "nav:close")))) {
            prompts.put(chat, new PendingText(p.command() + " " + text, p.until(), token));
        }
        return true;
    }

    private void promptGrant(long chat) {
        prompt(chat, "/admin_premium", BotActions.label(lang(chat),
                "Введите ID и число дней через пробел (0 — отключить).",
                "Введіть ID і кількість днів через пробіл (0 — вимкнути).",
                "Zadejte ID a počet dní oddělené mezerou (0 pro odebrání přístupu).",
                "Enter the ID and days separated by a space (0 to revoke access).") + "\n123456789 30");
    }

    private void navigate(long chat, String action, String username, String locale) {
        String language = lang(chat);
        if (action.startsWith("confirm:")) {
            if (!isAdmin(chat)) return;
            PendingText p = prompts.get(chat);
            if (p != null && p.token() != null && action.equals("confirm:" + p.token())
                    && prompts.remove(chat, p) && p.until().isAfter(java.time.Instant.now())) {
                if (p.command().startsWith("/admin_payreply ")) handleCommand(chat, username, locale, p.command());
                else selection.handle(chat, p.command(), language, adminChatIds);
            } else sendMessage(chat, "⌛", BotActions.dashboard(language));
            return;
        }
        if (action.equals("close")) {
            if (isAdmin(chat)) sendMessage(chat, "🛠 AutoCZ", BotActions.dashboard(language));
            else selection.handle(chat, "/premium", language, adminChatIds);
            return;
        }
        if (action.matches("help|start|services|paysupport|filter|myfilter|find|favorites|language|resetfilter|sell")) {
            handleCommand(chat, username, locale, "/" + action);
            return;
        }
        if (!isAdmin(chat)) return;
        if (action.equals("grant")) promptGrant(chat);
        else if (action.matches("admin|admin_(owner_list|incomplete|premium_stats|premium_broadcast|bank|payments)")) {
            handleCommand(chat, username, locale, "/" + action);
        } else if (action.matches("admin_(picks|premium|pick:[1-9][0-9]{0,17})")) {
            selection.handle(chat, "/" + action.replace(':', ' '), language, adminChatIds);
        } else if (action.matches("admin_(reply|payreply):[1-9][0-9]{0,17}")) {
            prompt(chat, "/" + action.replace(':', ' '), BotActions.reply(language) + " · " + action.split(":")[1] + " · ≤ 3900");
        }
    }

    private void sendListingPrompt(long chat, String field, String text) {
        BotStep step = userStateService.getStep(chat);
        var keyboard = BotActions.listing(lang(chat), field, step);
        if (step == BotStep.SELL_EDIT_VALUE) {
            var edit = userListingService.findEditSession(chat).orElse(null);
            if (edit == null) return;
            if (!field.equals(edit.field())) {
                keyboard = BotActions.listing(lang(chat), edit.field(), step);
                text = sellInvalid(chat, edit.field());
            }
            for (var row : keyboard.getKeyboard()) {
                for (var button : row) button.setCallbackData(button.getCallbackData() + ":" + edit.carId());
            }
        }
        sendMessage(chat, text, keyboard);
    }

    private void listingAction(long chat, String data, String username) {
        String[] parts = data.split(":");
        BotStep step = userStateService.getStep(chat);
        if (step == null || parts.length < 4 || !step.name().equals(parts[2])) return;
        if (step == BotStep.SELL_EDIT_VALUE) {
            var edit = userListingService.findEditSession(chat).orElse(null);
            if (edit == null || parts.length != 5 || !parts[4].equals(edit.carId().toString()) || !parts[3].equals(edit.field())) return;
            if (parts[1].equals("cancel")) handleListingEditText(chat, "/cancel");
            else if (parts[1].equals("skip") && (edit.field().equals("photo") || edit.field().equals("description"))) {
                handleListingEditText(chat, "/skip");
            }
        } else if (isSellStep(step)) {
            if (parts[1].equals("cancel")) cancelSellFlow(chat);
            else if (parts[1].equals("skip") && (step == BotStep.SELL_DESCRIPTION || step == BotStep.SELL_PHOTO)) {
                handleSellText(chat, username, "/skip");
            }
        }
    }

    private void paymentMessage(long chat, String text) {
        sendMessage(chat, text, InlineKeyboardMarkup.builder().keyboard(List.of(BotActions.support(lang(chat)),
                BotActions.row("⬅️ Premium", "filter_premium"))).build());
    }

    private void handleCommand(Long chatId, String username, String telegramLanguageCode, String text) {
        switch (botInputParser.command(text)) {
            case "/start" -> {
                resetActiveInputFlows(chatId);
                handleStart(chatId, username, telegramLanguageCode);
            }
            case "/latest", "/services" -> {
                resetActiveInputFlows(chatId);
                showServices(chatId);
            }
            case "/find" -> {
                resetActiveInputFlows(chatId);
                handleFind(chatId);
            }
            case "/favorites" -> {
                resetActiveInputFlows(chatId);
                handleFavorites(chatId);
            }
            case "/sell" -> {
                resetActiveInputFlows(chatId);
                startSellFlowSafely(chatId);
            }
            case "/mycars" -> {
                resetActiveInputFlows(chatId);
                handleMyCars(chatId);
            }
            case "/skip" -> {
                BotStep step = userStateService.getStep(chatId);
                if (step == BotStep.EDITING_MODEL_QUERY || step == BotStep.WAITING_MODEL_QUERY) {
                    clearModelQuery(chatId);
                } else if (step == BotStep.SELL_DESCRIPTION || step == BotStep.SELL_PHOTO) {
                    handleSellText(chatId, username, text);
                } else if (step == BotStep.SELL_EDIT_VALUE) {
                    handleListingEditText(chatId, text);
                } else {
                    sendMessage(
                            chatId,
                            messages.get(lang(chatId), "command.unknown"),
                            keyboardFactory.mainMenuKeyboard(lang(chatId))
                    );
                }
            }
            case "/cancel" -> {
                if (userStateService.getStep(chatId) == BotStep.EDITING_MODEL_QUERY) {
                    finishEditField(chatId);
                } else if (userStateService.getStep(chatId) == BotStep.WAITING_MODEL_QUERY) {
                    handleWizardBack(chatId, "brand");
                } else if (isSellStep(userStateService.getStep(chatId))) {
                    cancelSellFlow(chatId);
                } else if (userStateService.getStep(chatId) == BotStep.SELL_EDIT_VALUE) {
                    userListingService.clearEditSession(chatId);
                    userStateService.reset(chatId);
                    sendMessage(chatId, sellCancelledText(chatId), keyboardFactory.mainMenuKeyboard(lang(chatId)));
                } else {
                    sendMessage(
                            chatId,
                            messages.get(lang(chatId), "command.unknown"),
                            keyboardFactory.mainMenuKeyboard(lang(chatId))
                    );
                }
            }
            case "/help" -> handleHelp(chatId);
            case "/filter" -> {
                resetActiveInputFlows(chatId);
                startNewFilterSetup(chatId);
            }
            case "/admin_premium_broadcast" -> {
                if (chatId > 0 && isAdmin(chatId)) announcement.preview(chatId, lang(chatId));
            }
            case "/admin_premium_stats" -> {
                if (chatId > 0 && isAdmin(chatId)) showPremiumStats(chatId, 7);
            }
            case "/admin_bank" -> {
                if (chatId <= 0 || !isAdmin(chatId)) return;
                var queue = bank.pending();
                if (queue.isEmpty()) sendMessage(chatId, "Нет заявок на проверку.");
                queue.forEach(request -> sendBankReview(chatId, request));
            }
            case "/admin_payments" -> {
                if (chatId > 0 && isAdmin(chatId)) {
                    sendMessage(chatId, stars.summary());
                    stars.pending(0).forEach(request -> sendStarReview(chatId, request));
                }
            }
            case "/admin_payreply" -> {
                if (chatId <= 0 || !isAdmin(chatId)) return;
                String[] parts = text.split("\\s+", 3);
                if (parts.length != 3 || !parts[1].matches("[1-9][0-9]{0,17}") || parts[2].length() > 3900) {
                    sendMessage(chatId, BotActions.reply(lang(chatId)) + " · ID · ≤ 3900", BotActions.dashboard(lang(chatId)));
                    return;
                }
                boolean sent = telegramDeliveryService.sendText(Long.parseLong(parts[1]), "🆘 AutoCZ Premium\n" + parts[2], null);
                sendMessage(chatId, sent ? "✅" : "⚠️ Не доставлено");
            }
            case "/paysupport" -> {
                if (chatId <= 0) return;
                String problem = text.replaceFirst("^\\S+\\s*", "");
                if (!problem.isBlank()) {
                    boolean sent = false;
                    for (long admin : adminChatIds) {
                        if (admin > 0) sent |= telegramDeliveryService.sendText(admin, "🆘 AutoCZ Premium · ID " + chatId
                                + "\n\n" + problem.substring(0, Math.min(3500, problem.length())),
                                PremiumAccess.button(BotActions.reply(lang(admin)), "nav:admin_payreply:" + chatId));
                    }
                    paymentMessage(chatId, sent ? "✅ AutoCZ · ID " + chatId : "⚠️ AutoCZ · ❌");
                    return;
                }
                String hint = switch (lang(chatId)) {
                    case "ru" -> "Опишите проблему и дату платежа одним сообщением. Без паролей и реквизитов.";
                    case "uk" -> "Опишіть проблему та дату оплати одним повідомленням. Без паролів і реквізитів.";
                    case "cs" -> "V jedné zprávě popište problém a datum platby. Bez hesel a bankovních údajů.";
                    default -> "Describe the issue and payment date in one message. No passwords or bank details.";
                };
                prompt(chatId, "/paysupport", hint);
            }
            case "/filters" -> showFilterSlots(chatId);
            case "/myfilter" -> {
                resetActiveInputFlows(chatId);
                showCurrentFilter(chatId);
            }
            case "/resetfilter" -> confirmResetFilter(chatId);
            case "/language" -> {
                resetActiveInputFlows(chatId);
                handleLanguage(chatId);
            }
            case "/admin" -> handleAdmin(chatId);
            case "/admin_owner_list" -> handleAdminOwnerList(chatId);
            case "/admin_incomplete" -> handleAdminIncomplete(chatId);
            default -> sendMessage(
                    chatId,
                    messages.get(lang(chatId), "command.unknown"),
                    keyboardFactory.mainMenuKeyboard(lang(chatId))
            );
        }
    }

    private void handleStart(Long chatId, String username, String telegramLanguageCode) {

        subscriberService.subscribe(chatId, username);

        UserFilterEntity filter = userFilterService.primary(chatId);

        if (filter.getLanguageCode() == null || filter.getLanguageCode().isBlank()) {
            filter.setLanguageCode(resolveLanguageCode(telegramLanguageCode));
            userFilterService.save(filter);
        }

        String lang = lang(chatId);

        sendMessage(
                chatId,
                messages.get(lang, "start.welcome"),
                keyboardFactory.mainMenuKeyboard(lang)
        );
    }

    private boolean isEditingStep(BotStep step) {
        return step == BotStep.EDITING_CAR_TYPE
                || step == BotStep.EDITING_BRAND
                || step == BotStep.EDITING_MODEL_QUERY
                || step == BotStep.EDITING_MAX_PRICE
                || step == BotStep.EDITING_LOCATION
                || step == BotStep.EDITING_MAX_MILEAGE
                || step == BotStep.EDITING_TRANSMISSION
                || step == BotStep.EDITING_FUEL_TYPE
                || step == BotStep.EDITING_YEAR_FROM;
    }
    private boolean isFilterEditFlow(Long chatId) {
        return filterWorkflowService.isEditing(chatId) || isEditingStep(userStateService.getStep(chatId));
    }

    private void showFilterSlots(Long chatId) {
        resetActiveInputFlows(chatId);
        String language = lang(chatId);
        boolean premium = userFilterService.premium(chatId);
        int selected = userFilterService.getOrCreate(chatId).getFilterSlot();
        var filters = userFilterService.accessible(chatId);
        List<String> labels = new ArrayList<>();
        for (int slot = 1; slot <= (premium ? 5 : 1); slot++) {
            int number = slot;
            var filter = filters.stream().filter(f -> f.getFilterSlot() == number).findFirst().orElse(null);
            String label = (selected == slot ? "✓ " : "") + "№" + slot + "  ";
            if (!userFilterService.isConfigured(filter)) {
                label += "＋ " + messages.get(language, "menu.filter");
            } else {
                String brand = formatBrand(language, filter.getBrand());
                if (brand.length() > 22) brand = brand.substring(0, 21) + "…";
                String model = filter.getModelQuery() == null ? "" : filter.getModelQuery().trim();
                if (model.length() > 12) model = model.substring(0, 11) + "…";
                label += (filter.isFilterReady() ? "🔔 " : "✏️ ") + brand + " " + model
                        + (filter.getMaxPrice() == null ? "" : " · " + filter.getMaxPrice() + " Kč");
            }
            labels.add(label);
        }
        String hint = switch (language) {
            case "ru" -> "✓ — выбран для поиска и редактирования. 🔔 — участвует в рассылке. ✏️ — завершите настройку. После Premium работает только №1.";
            case "uk" -> "✓ — вибрано для пошуку й редагування. 🔔 — для сповіщень. ✏️ — завершіть налаштування. Після Premium працює лише №1.";
            case "cs" -> "✓ — hledání a úpravy. 🔔 — upozornění. ✏️ — dokončete nastavení. Po skončení Premium zůstane aktivní jen č. 1.";
            default -> "✓ for search and editing. 🔔 for alerts. ✏️ finish setup. Only #1 stays active when Premium ends.";
        };
        sendMessage(chatId, CarBotKeyboardFactory.filterMenuLabel(language) + "\n\n" + hint,
                keyboardFactory.filterSlots(labels, premium));
    }

    private void startNewFilterSetup(Long chatId) {
        String currentLang = lang(chatId);

        UserFilterEntity filter = filterWorkflowService.beginSetup(chatId, currentLang);

        userStateService.setStep(chatId, BotStep.WAITING_CAR_TYPE);

        sendMessage(
                chatId,
                "📋 №" + filter.getFilterSlot() + "\n" + messages.get(currentLang, "carType.choose"),
                keyboardFactory.carTypeKeyboard(currentLang, filter.getCarType(), true)
        );
    }

    private void editFilterSetup(Long chatId) {
        UserFilterEntity filter = filterWorkflowService.getOrCreate(chatId);

        userStateService.setStep(chatId, BotStep.WAITING_CAR_TYPE);

        sendMessage(
                chatId,
                buildCarTypeSelectionText(chatId, filter.getCarType()),
                keyboardFactory.carTypeKeyboard(lang(chatId), filter.getCarType(), true)
        );
    }

    private void showFilterEditMenu(Long chatId) {
        UserFilterEntity filter = userFilterService.findByChatId(chatId).orElse(null);

        if (!userFilterService.isConfigured(filter)) {
            editFilterSetup(chatId);
            return;
        }

        filterWorkflowService.beginEditing(chatId);
        sendFilterEditFieldsMenu(chatId);
    }

    private void sendFilterEditFieldsMenu(Long chatId) {
        String currentLang = lang(chatId);

        sendMessage(
                chatId,
                "✏️ " + messages.get(currentLang, "button.editFilter"),
                keyboardFactory.myFilterEditFieldsKeyboard(currentLang)
        );
    }

    private void finishEditField(Long chatId) {
        userStateService.setStep(chatId, BotStep.NONE);
        filterWorkflowService.finishEditing(chatId);
        sendFilterEditFieldsMenu(chatId);
    }

    private void sendStarReview(long admin, StarPayments.Review request) {
        sendMessage(admin, "Получено 350 ⭐ · №" + request.id() + " · ID " + request.chat(),
                PremiumAccess.button("✅ Premium +30 " + BotActions.label(lang(admin), "дней", "днів", "dní", "days"), "stars:approve:" + request.id()));
    }

    private void sendBankReview(long admin, BankPayments.Request request) {
        var keyboard = PremiumAccess.button("✅ " + BotActions.label(lang(admin), "Подтвердить", "Підтвердити", "Potvrdit", "Confirm"), "bank:yes:" + request.id());
        var rows = new java.util.ArrayList<>(keyboard.getKeyboard());
        rows.addAll(PremiumAccess.button("❌ " + BotActions.label(lang(admin), "Отклонить", "Відхилити", "Zamítnout", "Reject"), "bank:no:" + request.id()).getKeyboard());
        sendMessage(admin, "Сверьте поступление в банке • " + request.amount() + " Kč\nVS " + request.id()
                + "\nChat ID " + request.chat() + " • Premium +" + request.days() + " дней",
                InlineKeyboardMarkup.builder().keyboard(rows).build());
    }

    private void showPremiumStats(long chat, int days) {
        var language = lang(chat);
        var row = new org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow();
        for (int period : new int[]{7, 30, 0}) {
            row.addAll(PremiumAccess.button(period == 0 ? BotActions.label(language, "Всё время", "Увесь час", "Celkem", "All time") : period + " " + BotActions.label(language, "дней", "днів", "dní", "days"),
                    "premium_stats:" + period).getKeyboard().get(0));
        }
        sendMessage(chat, analytics.report(days, language), InlineKeyboardMarkup.builder().keyboard(List.of(row)).build());
    }

    private boolean paymentPending(long chat) {
        return bank.awaitingReview(chat) || !stars.pending(chat).isEmpty();
    }

    private void showPaymentMethods(long chat) {
        String language = lang(chat);
        if (paymentPending(chat)) {
            paymentMessage(chat, BankPayments.copy(language).pending());
            return;
        }
        if (adminChatIds.stream().noneMatch(id -> id > 0)) {
            paymentMessage(chat, "⚠️ AutoCZ Premium");
            return;
        }
        var rows = new ArrayList<org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow>();
        if (bankEnabled) {
            for (var method : bank.methods()) {
                rows.addAll(PremiumAccess.button(method.label() + " · 99 Kč", "bank:method:" + method.code()).getKeyboard());
            }
        }
        rows.addAll(PremiumAccess.button("⭐ Telegram Stars · " + StarPayments.PRICE, "premium:stars").getKeyboard());
        rows.addAll(PremiumAccess.button("⬅️ Premium", "filter_premium").getKeyboard());
        String prompt = switch (language) {
            case "uk" -> "Оберіть спосіб оплати Premium на 30 днів";
            case "ru" -> "Выберите способ оплаты Premium на 30 дней";
            case "cs" -> "Vyberte způsob platby za Premium na 30 dní";
            default -> "Choose how to pay for 30 days of Premium";
        };
        sendMessage(chat, "💎 " + prompt, InlineKeyboardMarkup.builder().keyboard(rows).build());
    }

    private void handleBank(long chat, String data) {
        var copy = BankPayments.copy(lang(chat));
        if (data.matches("bank:(yes|no):[0-9]{1,10}")) {
            if (!isAdmin(chat)) return;
            boolean approve = data.startsWith("bank:yes:");
            var result = bank.review(chat, Long.parseLong(data.split(":")[2]), approve);
            if (result == null) {
                sendMessage(chat, "Заявка уже обработана или подписчик не найден.");
                return;
            }
            sendMessage(chat, "VS " + result.id() + (approve ? " подтверждён" : " отклонён"));
            var target = BankPayments.copy(lang(result.chat()));
            paymentMessage(result.chat(), (approve ? target.approved() : target.rejected()) + " VS " + result.id());
            return;
        }
        if (data.matches("bank:paid:[0-9]{1,10}")) {
            var request = bank.submit(chat, Long.parseLong(data.split(":")[2]));
            if (request == null) {
                paymentMessage(chat, "⚠️ AutoCZ Premium");
                return;
            }
            paymentMessage(chat, copy.pending() + " VS " + request.id());
            adminChatIds.stream().filter(id -> id > 0).forEach(id -> sendBankReview(id, request));
            return;
        }
        if ("bank:open".equals(data)) {
            showPaymentMethods(chat);
            return;
        }
        var method = bank.methods().stream().filter(m -> data.equals("bank:method:" + m.code())).findFirst().orElse(null);
        if (!bankEnabled || adminChatIds.stream().noneMatch(id -> id > 0) || method == null) {
            paymentMessage(chat, "⚠️ AutoCZ Premium");
            return;
        }
        if (!stars.pending(chat).isEmpty()) {
            paymentMessage(chat, copy.pending());
            return;
        }
        var request = bank.open(chat);
        if (request != null && request.status().equals("OPEN")) analytics.record(chat, PremiumAnalytics.Event.BANK);
        if (request == null) paymentMessage(chat, "⚠️ AutoCZ Premium");
        else if ("PENDING".equals(request.status())) paymentMessage(chat, copy.pending() + " VS " + request.id());
        else {
            var rows = new ArrayList<>(PremiumAccess.button(copy.paid(), "bank:paid:" + request.id()).getKeyboard());
            if (method.online()) {
                var link = new org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow();
                link.add(org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton.builder()
                        .text(method.label()).url(method.destination()).build());
                rows.add(0, link);
            }
            rows.add(BotActions.support(lang(chat)));
            rows.addAll(PremiumAccess.button("⬅️", "premium:pay").getKeyboard());
            sendMessage(chat, "💎 AutoCZ Premium · " + method.label() + "\n\n" + copy.instructions()
                    + (method.online() ? "" : "\n\n" + method.destination())
                    + "\n" + BotActions.label(lang(chat), "Код платежа (VS)", "Код платежу (VS)",
                            "Variabilní symbol (VS)", "Payment reference (VS)") + " " + request.id(),
                    InlineKeyboardMarkup.builder().keyboard(rows).build());
        }
    }

    private void handleCallback(Update update) throws Exception {
        String data = botInputParser.callbackData(update.getCallbackQuery().getData());
        Long chatId = update.getCallbackQuery().getMessage().getChatId();
        telegramDeliveryService.onIncomingMessage(chatId);
        if ((data.startsWith("nav:") || data.startsWith("listing:")) &&
                (chatId <= 0 || !chatId.equals(update.getCallbackQuery().getFrom().getId()))) return;
        if (data.startsWith("guide:")) {
            answerCallback(update.getCallbackQuery().getId());
            if (chatId > 0 && chatId.equals(update.getCallbackQuery().getFrom().getId()))
                selection.guideAction(chatId, data, lang(chatId), adminChatIds);
            return;
        }
        if (!data.startsWith("nav:confirm:")) prompts.remove(chatId);
        selection.cancelInput(chatId);
        String callbackId = update.getCallbackQuery().getId();

        answerCallback(callbackId);
        if (data.startsWith("nav:") || data.startsWith("listing:")) {
            var from = update.getCallbackQuery().getFrom();
            if (data.startsWith("nav:")) navigate(chatId, data.substring(4), from.getUserName(), from.getLanguageCode());
            else listingAction(chatId, data, from.getUserName());
            return;
        }
        if ("premium:pick_cancel".equals(data)) {
            if (chatId > 0) selection.handle(chatId, "/premium", lang(chatId), adminChatIds);
            return;
        }
        if ("premium_launch:open".equals(data) || "premium_launch:trial".equals(data)) {
            if (chatId <= 0 || !chatId.equals(update.getCallbackQuery().getFrom().getId())) return;
            boolean activate = "premium_launch:trial".equals(data);
            selection.fromAnnouncement(chatId, lang(chatId), activate, adminChatIds);
            if (!activate) analytics.record(chatId, PremiumAnalytics.Event.OPEN);
            analytics.record(chatId, PremiumAnalytics.Event.ACTIVE);
            return;
        }
        if ("premium_launch:send".equals(data)) {
            if (chatId <= 0 || !isAdmin(chatId) || !chatId.equals(update.getCallbackQuery().getFrom().getId())) return;
            if (announcement.enqueue(chatId)) {
                sendMessage(chatId, "📣 ✅", PremiumAccess.button(BotActions.label(lang(chatId), "Статус", "Статус", "Stav", "Status"), "nav:admin_premium_broadcast"));
                announcement.dispatch();
            } else sendMessage(chatId, announcement.status());
            return;
        }
        if (data.startsWith("premium_stats:") || data.startsWith("survey:")) {
            if (chatId <= 0 || !chatId.equals(update.getCallbackQuery().getFrom().getId())) return;
            if (data.startsWith("survey:")) survey.answer(chatId, data, lang(chatId));
            else if (isAdmin(chatId) && data.matches("premium_stats:(7|30|0)")) {
                showPremiumStats(chatId, Integer.parseInt(data.split(":")[1]));
            }
            return;
        }
        if (chatId > 0) analytics.record(chatId, PremiumAnalytics.Event.ACTIVE);
        if (data.matches("stars:approve:[0-9]{1,18}")) {
            if (chatId <= 0 || !isAdmin(chatId) || !chatId.equals(update.getCallbackQuery().getFrom().getId())) return;
            Long target = stars.approve(chatId, Long.parseLong(data.split(":")[2]));
            if (target == null) sendMessage(chatId, "Платёж уже обработан, возвращён или подписчик не найден.");
            else {
                sendMessage(chatId, "Premium +30 дней · ID " + target);
                paymentMessage(target, BankPayments.copy(lang(target)).approved());
            }
            return;
        }
        if ("premium:pay".equals(data) || "premium:renew_expiry".equals(data)) {
            if (chatId > 0 && chatId.equals(update.getCallbackQuery().getFrom().getId())) {
                if ("premium:renew_expiry".equals(data)) analytics.recordExpiryClick(chatId);
                showPaymentMethods(chatId);
            }
            return;
        }
        if (data != null && data.startsWith("bank:")) {
            if (chatId > 0 && chatId.equals(update.getCallbackQuery().getFrom().getId())) handleBank(chatId, data);
            return;
        }
        if (chatId > 0 && "premium:stars".equals(data) && chatId.equals(update.getCallbackQuery().getFrom().getId())) {
            if (paymentPending(chatId)) {
                paymentMessage(chatId, BankPayments.copy(lang(chatId)).pending());
                return;
            }
            if (adminChatIds.stream().noneMatch(id -> id > 0)) {
                sendMessage(chatId, "⚠️ AutoCZ Premium · ⏸");
                return;
            }
            try {
                telegramClient.execute(StarPayments.invoice(chatId, lang(chatId)));
                analytics.record(chatId, PremiumAnalytics.Event.STARS);
            } catch (Exception ex) {
                paymentMessage(chatId, "⚠️ AutoCZ Premium");
                throw ex;
            }
            return;
        }
        int origin = 1; // Buttons sent before multiple filters belong to the original filter.
        if (data.matches("f[1-5]:.*")) {
            origin = data.charAt(1) - '0';
            data = data.substring(3);
        }
        if (filterAction(data) && userFilterService.getOrCreate(chatId).getFilterSlot() != origin) {
            showFilterSlots(chatId);
            return;
        }
        if ("filter_slots".equals(data)) {
            showFilterSlots(chatId);
            return;
        }
        if ("filter_premium".equals(data)) {
            analytics.record(chatId, PremiumAnalytics.Event.OPEN);
            selection.handle(chatId, "/premium", lang(chatId), adminChatIds);
            return;
        }
        if (data.matches("filter_slot:[1-5]")) {
            int slot = Integer.parseInt(data.substring("filter_slot:".length()));
            if (!userFilterService.select(chatId, slot)) {
                selection.handle(chatId, "/premium", lang(chatId), adminChatIds);
                return;
            }
            resetActiveInputFlows(chatId);
            var current = userFilterService.getOrCreate(chatId);
            if (!current.isFilterReady() || !userFilterService.isConfigured(current)) startNewFilterSetup(chatId);
            else showCurrentFilter(chatId);
            return;
        }
        if (chatId > 0 && data.matches("price_history:[0-9]{1,18}")) {
            long carId = Long.parseLong(data.substring("price_history:".length()));
            String language = lang(chatId);
            String history = priceHistory.display(chatId, carId, language);
            if (history == null) selection.handle(chatId, "/premium", language, adminChatIds);
            else {
                sendMessage(chatId, history);
                analytics.record(chatId, PremiumAnalytics.Event.HISTORY);
            }
            return;
        }
        if (chatId > 0 && data.matches("premium:(trial|pick|free|guided)")) {
            if (!chatId.equals(update.getCallbackQuery().getFrom().getId())) return;
            String action = switch (data) {
                case "premium:trial" -> "/trial";
                case "premium:guided" -> "/pick_guided";
                case "premium:free" -> "/pick";
                default -> "/pick_menu";
            };
            selection.handle(chatId, action, lang(chatId), adminChatIds);
            if (data.equals("premium:trial")) analytics.record(chatId, PremiumAnalytics.Event.ACTIVE);
            return;
        }

        if ("browse_next".equals(data)) {
            handleBrowseNext(chatId);
            return;
        }

        if ("browse_prev".equals(data)) {
            handleBrowsePrev(chatId);
            return;
        }

        if ("find_restart".equals(data)) {
            handleFindRestart(chatId);
            return;
        }

        if ("find_stop".equals(data)) {
            handleFindStop(chatId);
            return;
        }
        if ("myfilter_find".equals(data)) {
            handleFind(chatId);
            return;
        }

        if ("myfilter_edit".equals(data)) {
            showFilterEditMenu(chatId);
            return;
        }

        if (data.startsWith("myfilter_field:")) {
            handleEditFieldSafely(chatId, data.substring("myfilter_field:".length()));
            return;
        }

        if (data.startsWith("edit_field:")) {
            handleEditFieldSafely(chatId, data.substring("edit_field:".length()));
            return;
        }

        if ("myfilter_reset".equals(data)) {
            confirmResetFilter(chatId);
            return;
        }

        if ("myfilter_reset_confirm".equals(data)) {
            resetFilter(chatId);
            return;
        }

        if ("myfilter_reset_cancel".equals(data)) {
            showCurrentFilter(chatId);
            return;
        }

        if ("notif_settings".equals(data)) {
            showNotificationSettings(chatId);
            return;
        }

        if ("notif_pause_toggle".equals(data)) {
            notificationSettingsService.togglePause(chatId);
            showNotificationSettings(chatId);
            return;
        }

        if (data.startsWith("notif_mode:")) {
            notificationSettingsService.setMode(chatId, data.substring("notif_mode:".length()));
            showNotificationSettings(chatId);
            return;
        }

        if (data.startsWith("notif_limit:")) {
            notificationSettingsService.setDailyLimit(chatId, Integer.parseInt(data.substring("notif_limit:".length())));
            showNotificationSettings(chatId);
            return;
        }

        if ("show_myfilter".equals(data)) {
            showCurrentFilter(chatId);
            return;
        }

        if (isSellStartCallback(data)) {
            startSellFlowSafely(chatId);
            return;
        }

        if (isMyCarsCallback(data)) {
            handleMyCars(chatId);
            return;
        }

        if ("service_dp_document".equals(data)) {
            showDpDocumentService(chatId);
            return;
        }

        if ("service_support_project".equals(data)) {
            showSupportProject(chatId);
            return;
        }

        if ("service_back".equals(data)) {
            showServices(chatId);
            return;
        }

        if ("service_support_raiffeisen".equals(data)) {
            showRaiffeisenSupport(chatId);
            return;
        }

        if (data.startsWith("fav_add:")) {
            handleAddFavorite(chatId, data.substring("fav_add:".length()));
            return;
        }

        if (data.startsWith("fav_remove:")) {
            handleRemoveFavorite(chatId, data.substring("fav_remove:".length()));
            return;
        }

        if ("sell_confirm".equals(data)) {
            submitSellDraft(chatId);
            return;
        }

        if ("sell_cancel".equals(data)) {
            cancelSellFlow(chatId);
            return;
        }

        if (data.startsWith("sell_remove:")) {
            handleRemoveUserListing(chatId, data.substring("sell_remove:".length()));
            return;
        }

        if (data.startsWith("sell_delete:")) {
            handleDeleteUserListing(chatId, data.substring("sell_delete:".length()));
            return;
        }

        if (data.startsWith("sell_edit_menu:")) {
            handleListingEditMenu(chatId, data.substring("sell_edit_menu:".length()));
            return;
        }

        if (data.startsWith("sell_edit:")) {
            handleListingEditStart(chatId, data.substring("sell_edit:".length()));
            return;
        }

        if (data.startsWith("sell_admin_approve:")) {
            handleAdminReview(chatId, data.substring("sell_admin_approve:".length()), true);
            return;
        }

        if (data.startsWith("sell_admin_reject:")) {
            handleAdminReview(chatId, data.substring("sell_admin_reject:".length()), false);
            return;
        }

        if (data.startsWith("lang:")) {
            handleLanguageCallback(chatId, data.substring("lang:".length()));
            return;
        }

        if (data.startsWith("wizard_back:")) {
            handleWizardBack(chatId, data.substring("wizard_back:".length()));
            return;
        }

        if ("model_query:skip".equals(data)) {
            clearModelQuery(chatId);
            return;
        }

        if ("model_query:back".equals(data)) {
            handleModelQueryBack(chatId);
            return;
        }

        if (data.startsWith("car_type:toggle:")) {
            handleCarTypeToggle(update, chatId, data.substring("car_type:toggle:".length()));
            return;
        }

        if ("car_type:any".equals(data)) {
            handleCarTypeAny(chatId);
            return;
        }

        if ("car_type:done".equals(data)) {
            handleCarTypeDone(update, chatId);
            return;
        }

        if (data.startsWith("brand:toggle:")) {
            handleBrandToggle(update, chatId, data.substring("brand:toggle:".length()), false);
            return;
        }

        if (data.startsWith("brand_other:toggle:")) {
            handleBrandToggle(update, chatId, data.substring("brand_other:toggle:".length()), true);
            return;
        }

        if ("brand_page:main".equals(data)) {
            showBrandPage(update, chatId, false);
            return;
        }

        if ("brand_page:other".equals(data)) {
            showBrandPage(update, chatId, true);
            return;
        }

        if ("brand:any".equals(data)) {
            handleBrandAny(chatId);
            return;
        }

        if ("brand:done".equals(data)) {
            handleBrandDone(chatId);
            return;
        }

        if (data.startsWith("max_price:")) {
            handleMaxPriceCallback(chatId, data.substring("max_price:".length()));
            return;
        }

        if (data.startsWith("location:")) {
            handleLocationCallback(chatId, data.substring("location:".length()));
            return;
        }

        if (data.startsWith("mileage:")) {
            handleMileageCallback(chatId, data.substring("mileage:".length()));
            return;
        }

        if (data.startsWith("transmission:")) {
            handleTransmissionCallback(chatId, data.substring("transmission:".length()));
            return;
        }

        if (data.startsWith("fuel_type:")) {
            handleFuelTypeCallback(chatId, data.substring("fuel_type:".length()));
            return;
        }

        if (data.startsWith("year_from:")) {
            handleYearFromCallback(chatId, data.substring("year_from:".length()));
            return;
        }

        String legacyEditField = botInputParser.legacyEditField(data);
        if (legacyEditField != null) {
            handleEditFieldSafely(chatId, legacyEditField);
            return;
        }

        log.warn("BOT CALLBACK unknown");
        showCurrentFilter(chatId);
    }

    private void handleWizardBack(Long chatId, String targetStep) {
        UserFilterEntity filter = userFilterService.getOrCreate(chatId);
        String lang = lang(chatId);

        if (isFilterEditFlow(chatId)) {
            finishEditField(chatId);
            return;
        }

        switch (targetStep) {
            case "menu" -> {
                userStateService.setStep(chatId, BotStep.NONE);
                sendMessage(
                        chatId,
                        messages.get(lang, "menu.ready"),
                        keyboardFactory.mainMenuKeyboard(lang)
                );
            }

            case "car_type" -> {
                userStateService.setStep(chatId, BotStep.WAITING_CAR_TYPE);
                sendMessage(
                        chatId,
                        buildCarTypeSelectionText(chatId, filter.getCarType()),
                        keyboardFactory.carTypeKeyboard(lang, filter.getCarType(), true)
                );
            }

            case "brand" -> {
                userStateService.setStep(chatId, BotStep.WAITING_BRAND);
                sendMessage(
                        chatId,
                        buildBrandSelectionText(chatId, parseValues(filter.getBrand())),
                        keyboardFactory.brandKeyboard(lang, filter.getBrand(), true)
                );
            }

            case "model_query" -> {
                userStateService.setStep(chatId, BotStep.WAITING_MODEL_QUERY);
                sendMessage(
                        chatId,
                        messages.get(lang, "model.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.modelQueryKeyboard(lang, true)
                );
            }

            case "max_price" -> {
                userStateService.setStep(chatId, BotStep.WAITING_MAX_PRICE);
                sendMessage(
                        chatId,
                        messages.get(lang, "price.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.maxPriceKeyboard(lang, true)
                );
            }

            case "location" -> {
                userStateService.setStep(chatId, BotStep.WAITING_LOCATION);
                sendMessage(
                        chatId,
                        messages.get(lang, "location.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.locationKeyboard(lang, true)
                );
            }

            case "max_mileage" -> {
                userStateService.setStep(chatId, BotStep.WAITING_MAX_MILEAGE);
                sendMessage(
                        chatId,
                        messages.get(lang, "mileage.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.mileageKeyboard(lang, true)
                );
            }

            case "transmission" -> {
                userStateService.setStep(chatId, BotStep.WAITING_TRANSMISSION);
                sendMessage(
                        chatId,
                        messages.get(lang, "transmission.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.transmissionKeyboard(lang, true)
                );
            }

            case "fuel_type" -> {
                userStateService.setStep(chatId, BotStep.WAITING_FUEL_TYPE);
                sendMessage(
                        chatId,
                        messages.get(lang, "fuelType.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.fuelTypeKeyboard(lang, true)
                );
            }

            case "year_from" -> {
                userStateService.setStep(chatId, BotStep.WAITING_YEAR_FROM);
                sendMessage(
                        chatId,
                        messages.get(lang, "yearFrom.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.yearFromKeyboard(lang, true)
                );
            }
        }
    }

    private void handleEditFieldSafely(Long chatId, String field) {
        try {
            handleEditField(chatId, field);
        } catch (Exception e) {
            log.error("BOT FILTER FIELD failed type={}", e.getClass().getSimpleName());
            sendMessage(
                    chatId,
                    BotActions.label(lang(chatId), "Не удалось открыть настройку фильтра.",
                            "Не вдалося відкрити налаштування фільтра.", "Nastavení filtru se nepodařilo otevřít.",
                            "Could not open filter settings."),
                    keyboardFactory.myFilterEditFieldsKeyboard(lang(chatId))
            );
        }
    }
    private void handleEditField(Long chatId, String field) {
        UserFilterEntity filter = filterWorkflowService.getOrCreate(chatId);
        String lang = lang(chatId);
        filterWorkflowService.beginEditing(chatId);

        switch (field) {
            case "car_type" -> {
                sendMessage(
                        chatId,
                        buildCarTypeSelectionText(chatId, filter.getCarType()),
                        keyboardFactory.carTypeKeyboard(lang, filter.getCarType(), true)
                );
            }
            case "brand" -> {
                sendMessage(
                        chatId,
                        buildBrandSelectionText(chatId, parseValues(filter.getBrand())),
                        keyboardFactory.brandKeyboard(lang, filter.getBrand(), true)
                );
            }
            case "model_query" -> {
                userStateService.setStep(chatId, BotStep.EDITING_MODEL_QUERY);
                sendMessage(
                        chatId,
                        messages.get(lang, "model.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.modelQueryKeyboard(lang, true)
                );
            }
            case "max_price" -> {
                sendMessage(
                        chatId,
                        messages.get(lang, "price.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.maxPriceKeyboard(lang, true)
                );
            }
            case "location" -> {
                sendMessage(
                        chatId,
                        messages.get(lang, "location.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.locationKeyboard(lang, true)
                );
            }
            case "max_mileage" -> {
                sendMessage(
                        chatId,
                        messages.get(lang, "mileage.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.mileageKeyboard(lang, true)
                );
            }
            case "transmission" -> {
                sendMessage(
                        chatId,
                        messages.get(lang, "transmission.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.transmissionKeyboard(lang, true)
                );
            }
            case "fuel_type" -> {
                sendMessage(
                        chatId,
                        messages.get(lang, "fuelType.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.fuelTypeKeyboard(lang, true)
                );
            }
            case "year_from" -> {
                sendMessage(
                        chatId,
                        messages.get(lang, "yearFrom.choose") + "\n\n" + buildFilterProgress(filter),
                        keyboardFactory.yearFromKeyboard(lang, true)
                );
            }
            default -> showCurrentFilter(chatId);
        }
    }

    private void handleModelQueryText(Long chatId, String text) {
        String value = limitText(text, 120);
        UserFilterEntity filter = filterWorkflowService.updateModelQuery(chatId, value);

        if (isFilterEditFlow(chatId)) {
            sendMessage(chatId, messages.get(lang(chatId), "filter.model.saved"));
            finishEditField(chatId);
            return;
        }

        showMaxPriceStep(chatId, filter, messages.get(lang(chatId), "filter.model.saved"));
    }

    private void clearModelQuery(Long chatId) {
        UserFilterEntity filter = filterWorkflowService.clearModelQuery(chatId);

        if (isFilterEditFlow(chatId)) {
            sendMessage(chatId, messages.get(lang(chatId), "filter.model.cleared"));
            finishEditField(chatId);
            return;
        }

        showMaxPriceStep(chatId, filter, messages.get(lang(chatId), "filter.model.cleared"));
    }

    private void handleModelQueryBack(Long chatId) {
        if (isFilterEditFlow(chatId)) {
            finishEditField(chatId);
            return;
        }

        handleWizardBack(chatId, "brand");
    }

    private void showModelQueryStep(Long chatId, UserFilterEntity filter, String introText) {
        userStateService.setStep(chatId, BotStep.WAITING_MODEL_QUERY);
        sendMessage(
                chatId,
                introText
                        + "\n\n"
                        + buildFilterProgress(filter)
                        + "\n\n"
                        + messages.get(lang(chatId), "model.choose"),
                keyboardFactory.modelQueryKeyboard(lang(chatId), true)
        );
    }

    private void showMaxPriceStep(Long chatId, UserFilterEntity filter, String introText) {
        userStateService.setStep(chatId, BotStep.WAITING_MAX_PRICE);
        sendMessage(
                chatId,
                introText
                        + "\n\n"
                        + buildFilterProgress(filter)
                        + "\n\n"
                        + messages.get(lang(chatId), "price.choose"),
                keyboardFactory.maxPriceKeyboard(lang(chatId), true)
        );
    }

    private void handleCarTypeToggle(Update update, Long chatId, String carTypeValue) {
        UserFilterEntity filter = filterWorkflowService.toggleCarType(chatId, carTypeValue);

        refreshCarTypeSelectionMessage(update, chatId, filter);
    }

    private void handleCarTypeAny(Long chatId) {
        boolean editing = isFilterEditFlow(chatId);
        UserFilterEntity filter = filterWorkflowService.clearCarTypes(chatId, !editing);

        if (editing) {
            finishEditField(chatId);
            return;
        }

        userStateService.setStep(chatId, BotStep.WAITING_BRAND);

        sendMessage(
                chatId,
                messages.get(lang(chatId), "filter.carType.saved")
                        + "\n\n"
                        + buildFilterProgress(filter)
                        + "\n\n"
                        + messages.get(lang(chatId), "brand.choose"),
                keyboardFactory.brandKeyboard(lang(chatId), filter.getBrand(), true)
        );
    }

    private void handleCarTypeDone(Update update, Long chatId) {
        UserFilterEntity filter = filterWorkflowService.getOrCreate(chatId);

        if (filter.getCarType() == null || filter.getCarType().isBlank()) {
            editMessageTextAndKeyboard(
                    chatId,
                    update.getCallbackQuery().getMessage().getMessageId(),
                    messages.get(lang(chatId), "carType.chooseAtLeastOne"),
                    keyboardFactory.carTypeKeyboard(lang(chatId), filter.getCarType(), true)
            );
            return;
        }

        boolean editing = isFilterEditFlow(chatId);
        filter = filterWorkflowService.finishCarTypes(chatId, !editing);

        if (editing) {
            finishEditField(chatId);
            return;
        }

        userStateService.setStep(chatId, BotStep.WAITING_BRAND);

        sendMessage(
                chatId,
                messages.get(lang(chatId), "filter.carType.saved")
                        + "\n\n"
                        + buildFilterProgress(filter)
                        + "\n\n"
                        + messages.get(lang(chatId), "brand.choose"),
                keyboardFactory.brandKeyboard(lang(chatId), filter.getBrand(), true)
        );
    }

    private void refreshCarTypeSelectionMessage(Update update, Long chatId, UserFilterEntity filter) {
        int messageId = update.getCallbackQuery().getMessage().getMessageId();

        editMessageTextAndKeyboard(
                chatId,
                messageId,
                buildCarTypeSelectionText(chatId, filter.getCarType()),
                keyboardFactory.carTypeKeyboard(lang(chatId), filter.getCarType(), true)
        );
    }

    private void handleBrandToggle(Update update, Long chatId, String brandValue, boolean otherPage) {
        UserFilterEntity filter = filterWorkflowService.toggleBrand(chatId, brandValue);
        Set<String> selected = parseValues(filter.getBrand());

        int messageId = update.getCallbackQuery().getMessage().getMessageId();

        editMessageTextAndKeyboard(
                chatId,
                messageId,
                buildBrandSelectionText(chatId, selected),
                otherPage
                        ? keyboardFactory.brandOtherKeyboard(lang(chatId), filter.getBrand(), true)
                        : keyboardFactory.brandKeyboard(lang(chatId), filter.getBrand(), true)
        );
    }

    private void showBrandPage(Update update, Long chatId, boolean otherPage) {
        UserFilterEntity filter = userFilterService.getOrCreate(chatId);
        int messageId = update.getCallbackQuery().getMessage().getMessageId();

        editMessageTextAndKeyboard(
                chatId,
                messageId,
                buildBrandSelectionText(chatId, parseValues(filter.getBrand())),
                otherPage
                        ? keyboardFactory.brandOtherKeyboard(lang(chatId), filter.getBrand(), true)
                        : keyboardFactory.brandKeyboard(lang(chatId), filter.getBrand(), true)
        );
    }

    private void handleBrandAny(Long chatId) {
        boolean editing = isFilterEditFlow(chatId);
        UserFilterEntity filter = filterWorkflowService.clearBrands(chatId, !editing);

        if (editing) {
            finishEditField(chatId);
            return;
        }

        showModelQueryStep(chatId, filter, messages.get(lang(chatId), "filter.brand.saved"));
    }

    private void handleBrandDone(Long chatId) {
        UserFilterEntity filter = filterWorkflowService.getOrCreate(chatId);

        if (filter.getBrand() == null || filter.getBrand().isBlank()) {
            sendMessage(
                    chatId,
                    messages.get(lang(chatId), "brand.chooseAtLeastOne"),
                    keyboardFactory.brandKeyboard(lang(chatId), filter.getBrand(), true)
            );
            return;
        }

        boolean editing = isFilterEditFlow(chatId);
        filter = filterWorkflowService.finishBrands(chatId, !editing);

        if (editing) {
            finishEditField(chatId);
            return;
        }

        showModelQueryStep(chatId, filter, messages.get(lang(chatId), "filter.brand.saved"));
    }

    private void handleMaxPriceCallback(Long chatId, String value) {
        Integer maxPrice = Integer.parseInt(value);
        UserFilterEntity filter = filterWorkflowService.setMaxPrice(chatId, maxPrice);

        if (isFilterEditFlow(chatId)) {
            finishEditField(chatId);
            return;
        }

        userStateService.setStep(chatId, BotStep.WAITING_LOCATION);

        sendMessage(
                chatId,
                messages.get(lang(chatId), "filter.price.saved")
                        + "\n\n"
                        + buildFilterProgress(filter)
                        + "\n\n"
                        + messages.get(lang(chatId), "location.choose"),
                keyboardFactory.locationKeyboard(lang(chatId), true)
        );
    }

    private void handleLocationCallback(Long chatId, String value) {
        UserFilterEntity filter = filterWorkflowService.setLocation(chatId, value);

        if (isFilterEditFlow(chatId)) {
            finishEditField(chatId);
            return;
        }

        userStateService.setStep(chatId, BotStep.WAITING_MAX_MILEAGE);

        sendMessage(
                chatId,
                messages.get(lang(chatId), "filter.location.saved")
                        + "\n\n"
                        + buildFilterProgress(filter)
                        + "\n\n"
                        + messages.get(lang(chatId), "mileage.choose"),
                keyboardFactory.mileageKeyboard(lang(chatId), true)
        );
    }

    private void handleMileageCallback(Long chatId, String value) {
        Integer maxMileage = Integer.parseInt(value);
        UserFilterEntity filter = filterWorkflowService.setMaxMileage(chatId, maxMileage);

        if (isFilterEditFlow(chatId)) {
            finishEditField(chatId);
            return;
        }

        userStateService.setStep(chatId, BotStep.WAITING_TRANSMISSION);

        sendMessage(
                chatId,
                messages.get(lang(chatId), "filter.mileage.saved")
                        + "\n\n"
                        + buildFilterProgress(filter)
                        + "\n\n"
                        + messages.get(lang(chatId), "transmission.choose"),
                keyboardFactory.transmissionKeyboard(lang(chatId), true)
        );
    }

    private void handleTransmissionCallback(Long chatId, String value) {
        UserFilterEntity filter = filterWorkflowService.setTransmission(chatId, value);

        if (isFilterEditFlow(chatId)) {
            finishEditField(chatId);
            return;
        }

        userStateService.setStep(chatId, BotStep.WAITING_FUEL_TYPE);

        sendMessage(
                chatId,
                messages.get(lang(chatId), "filter.transmission.saved")
                        + "\n\n"
                        + buildFilterProgress(filter)
                        + "\n\n"
                        + messages.get(lang(chatId), "fuelType.choose"),
                keyboardFactory.fuelTypeKeyboard(lang(chatId), true)
        );
    }

    private void handleFuelTypeCallback(Long chatId, String value) {
        UserFilterEntity filter = filterWorkflowService.setFuelType(chatId, value);

        if (isFilterEditFlow(chatId)) {
            finishEditField(chatId);
            return;
        }

        userStateService.setStep(chatId, BotStep.WAITING_YEAR_FROM);

        sendMessage(
                chatId,
                messages.get(lang(chatId), "filter.fuelType.saved")
                        + "\n\n"
                        + buildFilterProgress(filter)
                        + "\n\n"
                        + messages.get(lang(chatId), "yearFrom.choose"),
                keyboardFactory.yearFromKeyboard(lang(chatId), true)
        );
    }

    private void handleYearFromCallback(Long chatId, String value) {
        Integer yearFrom = Integer.parseInt(value);
        UserFilterEntity filter = filterWorkflowService.setYearFrom(chatId, yearFrom);
        if (filter.getFilterSlot() > 1) analytics.record(chatId, PremiumAnalytics.Event.valueOf("FILTER" + filter.getFilterSlot()));

        if (isFilterEditFlow(chatId)) {
            finishEditField(chatId);
            return;
        }

        userStateService.setStep(chatId, BotStep.COMPLETED);

        handleFind(chatId);
    }

    private void showServices(Long chatId) {
        sendMessage(
                chatId,
                messages.get(lang(chatId), "services.text"),
                keyboardFactory.servicesKeyboard(lang(chatId), isAdmin(chatId))
        );
    }

    private void showDpDocumentService(Long chatId) {
        sendMessage(
                chatId,
                messages.get(lang(chatId), "services.dpDocument.text"),
                keyboardFactory.dpDocumentKeyboard(lang(chatId))
        );
    }

    private void showSupportProject(Long chatId) {
        sendMessage(
                chatId,
                messages.get(lang(chatId), "services.supportProject.text"),
                keyboardFactory.supportProjectKeyboard(lang(chatId))
        );
    }

    private void showRaiffeisenSupport(Long chatId) {
        String account = supportRaiffeisenAccount == null || supportRaiffeisenAccount.isBlank()
                ? "-"
                : supportRaiffeisenAccount.trim();
        sendMessage(
                chatId,
                messages.get(lang(chatId), "services.supportProject.raiffeisen")
                        .replace("{account}", account),
                keyboardFactory.supportProjectKeyboard(lang(chatId))
        );
    }

    private void handleLatest(Long chatId) {
        List<CarEntity> cars = carRepository.findTop5ByOrderByCreatedAtDesc();

        if (cars.isEmpty()) {
            sendMessage(
                    chatId,
                    messages.get(lang(chatId), "cars.empty"),
                    keyboardFactory.mainMenuKeyboard(lang(chatId))
            );
            return;
        }

        sendMessage(
                chatId,
                messages.get(lang(chatId), "cars.latest")
        );

        for (CarEntity car : cars) {
            sendCarCard(chatId, car);
        }
    }

    private void handleFind(Long chatId) {
        String lang = lang(chatId);
        SearchWorkflowService.StartResult result = searchWorkflowService.start(chatId, 50);

        if (result.status() == SearchWorkflowService.StartResult.Status.FILTER_MISSING) {
            sendMessage(
                    chatId,
                    messages.get(lang, "filter.notConfigured"),
                    keyboardFactory.mainMenuKeyboard(lang)
            );
            return;
        }

        if (result.status() == SearchWorkflowService.StartResult.Status.EMPTY) {
            sendMessage(
                    chatId,
                    messages.get(lang, "cars.noMatches.pretty")
                            + buildRelaxSuggestion(chatId, 0),
                    keyboardFactory.myFilterActionsKeyboard(lang)
            );
            return;
        }

        sendMessage(
                chatId,
                buildFindSummary(chatId, result.cars().size()) + buildRelaxSuggestion(chatId, result.cars().size())
        );

        sendCurrentSearchCar(chatId);
    }

    private void handleFindRestart(Long chatId) {
        handleFind(chatId);
    }

    private void handleFindStop(Long chatId) {
        searchWorkflowService.stop(chatId);
        sendMessage(
                chatId,
                messages.get(lang(chatId), "cars.searchFinished"),
                keyboardFactory.mainMenuKeyboard(lang(chatId))
        );
    }

    private void handleBrowseNext(Long chatId) {
        if (searchWorkflowService.next(chatId).isEmpty()) {
            sendMessage(
                    chatId,
                    messages.get(lang(chatId), "cars.searchFinished"),
                    keyboardFactory.mainMenuKeyboard(lang(chatId))
            );
            return;
        }

        sendCurrentSearchCar(chatId);
    }

    private void handleBrowsePrev(Long chatId) {
        if (searchWorkflowService.previous(chatId).isEmpty()) {
            sendMessage(
                    chatId,
                    messages.get(lang(chatId), "cars.searchFinished"),
                    keyboardFactory.mainMenuKeyboard(lang(chatId))
            );
            return;
        }

        sendCurrentSearchCar(chatId);
    }

    private void sendCurrentSearchCar(Long chatId) {
        SearchWorkflowService.SearchItem item = searchWorkflowService.current(chatId).orElse(null);
        if (item == null) {
            sendMessage(
                    chatId,
                    messages.get(lang(chatId), "cars.searchFinished"),
                    keyboardFactory.mainMenuKeyboard(lang(chatId))
            );
            return;
        }

        CarEntity car = item.car();

        String text = formatCar(chatId, car, item.number(), item.total());

        sendCarMessage(
                chatId,
                car,
                text,
                keyboardFactory.searchBrowseKeyboard(
                        lang(chatId),
                        car.getId(),
                        car.getUrl(),
                        item.hasPrevious(),
                        item.hasNext()
                )
        );
    }

    private String buildFindSummary(Long chatId, int totalFound) {
        UserFilterEntity filter = userFilterService.findByChatId(chatId).orElse(null);
        String lang = lang(chatId);

        if (filter == null) {
            return messages.get(lang, "cars.matchesFound") + " " + totalFound;
        }

        return """
            %s %s

            %s: %s
            %s: %s
            %s: %s
            %s: %s
            %s: %s
            %s: %s
            %s: %s
            %s: %s
            %s: %s
            """.formatted(
                messages.get(lang, "cars.matchesFound"),
                totalFound,
                messages.get(lang, "label.carType"), formatCarType(lang, filter.getCarType()),
                messages.get(lang, "label.brand"), formatBrand(lang, filter.getBrand()),
                messages.get(lang, "label.model"), formatModelQuery(lang, filter.getModelQuery()),
                messages.get(lang, "label.maxPrice"), filter.getMaxPrice() == null ? messages.get(lang, "common.noLimit") : filter.getMaxPrice() + " Kč",
                messages.get(lang, "label.location"), formatLocation(lang, filter.getLocation()),
                messages.get(lang, "label.maxMileage"), filter.getMaxMileage() == null ? messages.get(lang, "common.noLimit") : filter.getMaxMileage() + " km",
                messages.get(lang, "label.transmission"), formatTransmission(lang, filter.getTransmission()),
                messages.get(lang, "label.fuelType"), formatFuelType(lang, filter.getFuelType()),
                messages.get(lang, "label.yearFrom"), filter.getYearFrom() == null ? messages.get(lang, "common.notImportant") : filter.getYearFrom().toString()
        );
    }

    private String buildRelaxSuggestion(Long chatId, int totalFound) {
        String lang = lang(chatId);
        UserFilterEntity filter = userFilterService.findByChatId(chatId).orElse(null);

        if (filter == null) {
            return "";
        }

        if (totalFound > 3) {
            return "";
        }

        StringBuilder sb = new StringBuilder();

        switch (lang) {
            case "ru" -> sb.append("\n\n💡 Подсказка:\n");
            case "uk" -> sb.append("\n\n💡 Підказка:\n");
            case "cs" -> sb.append("\n\n💡 Tip:\n");
            default -> sb.append("\n\n💡 Tip:\n");
        }

        if (filter.getMaxMileage() != null && filter.getMaxMileage() <= 150_000) {
            switch (lang) {
                case "ru" -> sb.append("• увеличьте максимальный пробег до 200 000–250 000 км\n");
                case "uk" -> sb.append("• збільште максимальний пробіг до 200 000–250 000 км\n");
                case "cs" -> sb.append("• zvyšte max. nájezd na 200 000–250 000 km\n");
                default -> sb.append("• increase max mileage to 200,000–250,000 km\n");
            }
        }

        if (filter.getYearFrom() != null && filter.getYearFrom() >= 2010) {
            switch (lang) {
                case "ru" -> sb.append("• снизьте минимальный год до 2005–2008\n");
                case "uk" -> sb.append("• зменште мінімальний рік до 2005–2008\n");
                case "cs" -> sb.append("• snižte minimální rok na 2005–2008\n");
                default -> sb.append("• lower minimum year to 2005–2008\n");
            }
        }

        if (filter.getBrand() != null && !filter.getBrand().isBlank()) {
            switch (lang) {
                case "ru" -> sb.append("• попробуйте выбрать другую марку\n");
                case "uk" -> sb.append("• спробуйте вибрати іншу марку\n");
                case "cs" -> sb.append("• zkuste vybrat jinou značku\n");
                default -> sb.append("• try a different brand\n");
            }
        }

        if (filter.getCarType() != null && !filter.getCarType().isBlank()) {
            switch (lang) {
                case "ru" -> sb.append("• можно убрать ограничение по типу кузова\n");
                case "uk" -> sb.append("• можна прибрати обмеження за типом кузова\n");
                case "cs" -> sb.append("• můžete zrušit omezení typu karoserie\n");
                default -> sb.append("• you can remove the body type restriction\n");
            }
        }

        return sb.toString().trim().isEmpty() ? "" : sb.toString();
    }

    private void handleAddFavorite(Long chatId, String carIdValue) {
        try {
            Long carId = Long.parseLong(carIdValue);
            boolean added = favoriteCarService.addToFavorites(chatId, carId);
            if (added) analytics.record(chatId, PremiumAnalytics.Event.FAVORITE);

            if (added) {
                sendMessage(chatId, messages.get(lang(chatId), "favorites.added"));
            } else {
                sendMessage(chatId, messages.get(lang(chatId), "favorites.alreadyExists"));
            }
        } catch (Exception e) {
            sendMessage(chatId, messages.get(lang(chatId), "favorites.error"));
        }
    }

    private void handleRemoveFavorite(Long chatId, String carIdValue) {
        try {
            Long carId = Long.parseLong(carIdValue);
            boolean removed = favoriteCarService.removeFromFavorites(chatId, carId);

            if (removed) {
                sendMessage(chatId, messages.get(lang(chatId), "favorites.removed"));
            } else {
                sendMessage(chatId, messages.get(lang(chatId), "favorites.notFound"));
            }
        } catch (Exception e) {
            sendMessage(chatId, messages.get(lang(chatId), "favorites.removeError"));
        }
    }

    private void handleFavorites(Long chatId) {
        List<CarEntity> favorites = favoriteCarService.getFavorites(chatId);

        if (favorites.isEmpty()) {
            sendMessage(
                    chatId,
                    messages.get(lang(chatId), "favorites.empty"),
                    keyboardFactory.mainMenuKeyboard(lang(chatId))
            );
            return;
        }

        sendMessage(
                chatId,
                messages.get(lang(chatId), "favorites.title") + " " + favorites.size()
        );

        for (CarEntity car : favorites) {
            sendCarMessage(
                    chatId,
                    car,
                    keyboardFactory.carCardKeyboard(lang(chatId), car.getId(), car.getUrl(), true)
            );
        }
    }

    private void sendCarCard(Long chatId, CarEntity car) {
        sendCarMessage(
                chatId,
                car,
                keyboardFactory.carCardKeyboard(lang(chatId), car.getId(), car.getUrl(), false)
        );
    }

    private void handleHelp(Long chatId) {
        sendMessage(
                chatId,
                messages.get(lang(chatId), "help.text"),
                keyboardFactory.helpKeyboard(lang(chatId))
        );
    }

    private void handleLanguage(Long chatId) {
        sendMessage(
                chatId,
                messages.get(lang(chatId), "language.choose"),
                keyboardFactory.languageKeyboard()
        );
    }

    private void handleLanguageCallback(Long chatId, String languageCode) {
        saveLanguage(chatId, languageCode);

        sendMessage(
                chatId,
                messages.get(lang(chatId), "language.changed"),
                keyboardFactory.mainMenuKeyboard(lang(chatId))
        );

        sendMessage(
                chatId,
                messages.get(lang(chatId), "language.nextStep"),
                keyboardFactory.afterLanguageChangedKeyboard(lang(chatId))
        );
    }

    private void startSellFlow(Long chatId) {
        userListingService.startDraft(chatId);
        userStateService.setStep(chatId, BotStep.SELL_BRAND);

        sendListingPrompt(chatId, "brand", sellPrompt(chatId, "brand"));
    }

    private void startSellFlowSafely(Long chatId) {
        try {
            startSellFlow(chatId);
        } catch (Exception e) {
            log.error("SELL FLOW start failed type={}", e.getClass().getSimpleName());
            sendMessage(chatId, switch (lang(chatId)) {
                case "ru" -> "Не удалось запустить добавление авто.";
                case "uk" -> "Не вдалося запустити додавання авто.";
                case "cs" -> "Nepodařilo se spustit přidání auta.";
                default -> "Could not start car listing.";
            }, PremiumAccess.button(keyboardFactory.sellMenuText(lang(chatId)), "nav:sell"));
        }
    }

    private void handleSellText(Long chatId, String username, String text) {
        if ("/cancel".equalsIgnoreCase(text)) {
            cancelSellFlow(chatId);
            return;
        }

        UserListingService.Draft draft = userListingService.getOrCreateDraft(chatId);
        draft.sellerUsername = username;

        BotStep step = userStateService.getStep(chatId);

        switch (step) {
            case SELL_BRAND -> {
                draft.brand = normalizeSellBrand(text);
                userStateService.setStep(chatId, BotStep.SELL_TITLE);
                sendListingPrompt(chatId, "title", sellPrompt(chatId, "title"));
            }
            case SELL_TITLE -> {
                draft.title = limitText(text, 180);
                userStateService.setStep(chatId, BotStep.SELL_PRICE);
                sendListingPrompt(chatId, "price", sellPrompt(chatId, "price"));
            }
            case SELL_PRICE -> {
                Integer price = parsePositiveInt(text);
                if (price == null || price < 1000 || price > 20_000_000) {
                    sendListingPrompt(chatId, "price", sellInvalid(chatId, "price"));
                    return;
                }
                draft.priceValue = price;
                userStateService.setStep(chatId, BotStep.SELL_YEAR);
                sendListingPrompt(chatId, "year", sellPrompt(chatId, "year"));
            }
            case SELL_YEAR -> {
                Integer year = parsePositiveInt(text);
                int currentYear = LocalDateTime.now().getYear() + 1;
                if (year == null || year < 1980 || year > currentYear) {
                    sendListingPrompt(chatId, "year", sellInvalid(chatId, "year"));
                    return;
                }
                draft.year = year;
                userStateService.setStep(chatId, BotStep.SELL_MILEAGE);
                sendListingPrompt(chatId, "mileage", sellPrompt(chatId, "mileage"));
            }
            case SELL_MILEAGE -> {
                Integer mileage = parsePositiveInt(text);
                if (mileage == null || mileage < 0 || mileage > 1_000_000) {
                    sendListingPrompt(chatId, "mileage", sellInvalid(chatId, "mileage"));
                    return;
                }
                draft.mileage = mileage;
                userStateService.setStep(chatId, BotStep.SELL_LOCATION);
                sendListingPrompt(chatId, "location", sellPrompt(chatId, "location"));
            }
            case SELL_LOCATION -> {
                draft.location = limitText(text, 120);
                userStateService.setStep(chatId, BotStep.SELL_FUEL_TYPE);
                sendListingPrompt(chatId, "fuel", sellPrompt(chatId, "fuel"));
            }
            case SELL_FUEL_TYPE -> {
                draft.fuelType = normalizeSellFuel(text);
                if (draft.fuelType == null) {
                    sendListingPrompt(chatId, "fuel", sellInvalid(chatId, "fuel"));
                    return;
                }
                userStateService.setStep(chatId, BotStep.SELL_TRANSMISSION);
                sendListingPrompt(chatId, "transmission", sellPrompt(chatId, "transmission"));
            }
            case SELL_TRANSMISSION -> {
                draft.transmission = normalizeSellTransmission(text);
                if (draft.transmission == null) {
                    sendListingPrompt(chatId, "transmission", sellInvalid(chatId, "transmission"));
                    return;
                }
                userStateService.setStep(chatId, BotStep.SELL_CAR_TYPE);
                sendListingPrompt(chatId, "carType", sellPrompt(chatId, "carType"));
            }
            case SELL_CAR_TYPE -> {
                draft.carType = normalizeSellCarType(text);
                if (draft.carType == null) {
                    sendListingPrompt(chatId, "carType", sellInvalid(chatId, "carType"));
                    return;
                }
                userStateService.setStep(chatId, BotStep.SELL_CONTACT);
                sendListingPrompt(chatId, "contact", sellPrompt(chatId, "contact"));
            }
            case SELL_CONTACT -> {
                draft.sellerContact = limitText(text, 180);
                userStateService.setStep(chatId, BotStep.SELL_DESCRIPTION);
                sendListingPrompt(chatId, "description", sellPrompt(chatId, "description"));
            }
            case SELL_DESCRIPTION -> {
                if ("/skip".equalsIgnoreCase(text) || "skip".equalsIgnoreCase(text)) {
                    draft.description = null;
                } else {
                    draft.description = limitText(text, 1000);
                }
                userStateService.setStep(chatId, BotStep.SELL_PHOTO);
                sendListingPrompt(chatId, "photo", sellPrompt(chatId, "photo"));
            }
            case SELL_PHOTO -> {
                if ("/skip".equalsIgnoreCase(text) || "skip".equalsIgnoreCase(text)) {
                    userStateService.setStep(chatId, BotStep.SELL_CONFIRM);
                    sendMessage(chatId, buildSellPreview(chatId, draft), keyboardFactory.sellConfirmKeyboard(lang(chatId)));
                    return;
                }
                sendListingPrompt(chatId, "photo", sellInvalid(chatId, "photo"));
            }
            case SELL_CONFIRM -> {
                userStateService.setStep(chatId, BotStep.SELL_CONFIRM);
                sendMessage(chatId, buildSellPreview(chatId, draft), keyboardFactory.sellConfirmKeyboard(lang(chatId)));
            }
            default -> {
                userStateService.reset(chatId);
                userListingService.clearDraft(chatId);
            }
        }
    }

    private void handleSellPhoto(Long chatId, String username, List<PhotoSize> photos) {
        UserListingService.Draft draft = userListingService.getOrCreateDraft(chatId);
        draft.sellerUsername = username;

        PhotoSize bestPhoto = photos == null ? null : photos.stream()
                .max(Comparator.comparing(PhotoSize::getFileSize, Comparator.nullsFirst(Integer::compareTo)))
                .orElse(null);

        if (bestPhoto == null || bestPhoto.getFileId() == null || bestPhoto.getFileId().isBlank()) {
            sendListingPrompt(chatId, "photo", sellInvalid(chatId, "photo"));
            return;
        }

        draft.imageUrl = bestPhoto.getFileId();
        userStateService.setStep(chatId, BotStep.SELL_CONFIRM);
        sendMessage(chatId, buildSellPreview(chatId, draft), keyboardFactory.sellConfirmKeyboard(lang(chatId)));
    }

    private void submitSellDraft(Long chatId) {
        UserListingService.Draft draft = userListingService.findDraft(chatId).orElse(null);
        if (draft == null || !draft.isComplete()) {
            startSellFlow(chatId);
            return;
        }
        CarEntity saved = userListingService.submitDraft(chatId, buildUserListingTitle(draft)).orElseThrow();
        userStateService.reset(chatId);

        sendMessage(chatId, sellSubmittedText(chatId), keyboardFactory.mainMenuKeyboard(lang(chatId)));
        notifyAdminsAboutUserListing(saved);
    }

    private void cancelSellFlow(Long chatId) {
        userListingService.clearDraft(chatId);
        userStateService.reset(chatId);
        sendMessage(chatId, sellCancelledText(chatId), keyboardFactory.mainMenuKeyboard(lang(chatId)));
    }

    private void handleMyCars(Long chatId) {
        List<CarEntity> cars = userListingService.findListings(chatId);
        if (cars.isEmpty()) {
            sendMessage(chatId, myCarsEmptyText(chatId), PremiumAccess.button(keyboardFactory.sellMenuText(lang(chatId)), "nav:sell"));
            return;
        }

        for (CarEntity car : cars) {
            sendCarMessage(
                    chatId,
                    car,
                    formatUserListing(chatId, car),
                    keyboardFactory.userListingKeyboard(lang(chatId), car.getId(), car.getListingStatus())
            );
        }
    }

    private void handleRemoveUserListing(Long chatId, String carIdValue) {
        Long carId = parseLong(carIdValue);
        if (carId == null) {
            return;
        }

        UserListingService.OwnershipResult result = userListingService.deactivate(chatId, carId);
        if (result == UserListingService.OwnershipResult.NOT_OWNER) {
            sendMessage(chatId, listingOwnershipDeniedText(chatId));
        } else if (result == UserListingService.OwnershipResult.UPDATED) {
            sendMessage(chatId, listingRemovedText(chatId), keyboardFactory.mainMenuKeyboard(lang(chatId)));
        }
    }

    private void handleDeleteUserListing(Long chatId, String carIdValue) {
        Long carId = parseLong(carIdValue);
        if (carId == null) {
            return;
        }

        UserListingService.OwnershipResult result = userListingService.delete(chatId, carId);
        if (result == UserListingService.OwnershipResult.NOT_OWNER) {
            sendMessage(chatId, listingOwnershipDeniedText(chatId));
        } else if (result == UserListingService.OwnershipResult.UPDATED) {
            sendMessage(chatId, listingDeletedText(chatId), keyboardFactory.mainMenuKeyboard(lang(chatId)));
        }
    }

    private void handleListingEditMenu(Long chatId, String carIdValue) {
        Long carId = parseLong(carIdValue);
        if (carId == null) {
            return;
        }

        if (userListingService.findOwned(chatId, carId).isPresent()) {
            sendMessage(chatId, editListingMenuText(chatId), keyboardFactory.userListingEditKeyboard(lang(chatId), carId));
        } else {
            sendMessage(chatId, listingOwnershipDeniedText(chatId));
        }
    }

    private void handleListingEditStart(Long chatId, String value) {
        String[] parts = value.split(":", 2);
        if (parts.length != 2) {
            return;
        }

        Long carId = parseLong(parts[0]);
        String field = parts[1];
        if (carId == null || !UserListingService.isEditableField(field)) {
            return;
        }
        if (userListingService.startEditing(chatId, carId, field)) {
            userStateService.setStep(chatId, BotStep.SELL_EDIT_VALUE);
            sendListingPrompt(chatId, field, editListingPrompt(chatId, field));
        } else {
            sendMessage(chatId, listingOwnershipDeniedText(chatId));
        }
    }

    private void handleListingEditText(Long chatId, String text) {
        UserListingService.EditSession session = userListingService.findEditSession(chatId).orElse(null);
        if (session == null) {
            userStateService.reset(chatId);
            return;
        }

        if ("/cancel".equalsIgnoreCase(text)) {
            userListingService.clearEditSession(chatId);
            userStateService.reset(chatId);
            sendMessage(chatId, sellCancelledText(chatId), keyboardFactory.mainMenuKeyboard(lang(chatId)));
            return;
        }

        if ("photo".equals(session.field())) {
            if ("/skip".equalsIgnoreCase(text) || "skip".equalsIgnoreCase(text)) {
                applyListingEdit(chatId, session, null);
                return;
            }
            sendListingPrompt(chatId, "photo", sellInvalid(chatId, "photo"));
            return;
        }

        applyListingEdit(chatId, session, text);
    }

    private void handleListingEditPhoto(Long chatId, List<PhotoSize> photos) {
        UserListingService.EditSession session = userListingService.findEditSession(chatId).orElse(null);
        if (session == null || !"photo".equals(session.field())) {
            sendListingPrompt(chatId, "photo", sellInvalid(chatId, "photo"));
            return;
        }

        PhotoSize bestPhoto = photos == null ? null : photos.stream()
                .max(Comparator.comparing(PhotoSize::getFileSize, Comparator.nullsFirst(Integer::compareTo)))
                .orElse(null);

        if (bestPhoto == null || bestPhoto.getFileId() == null || bestPhoto.getFileId().isBlank()) {
            sendListingPrompt(chatId, "photo", sellInvalid(chatId, "photo"));
            return;
        }

        applyListingEdit(chatId, session, bestPhoto.getFileId());
    }

    private void applyListingEdit(Long chatId, UserListingService.EditSession session, String value) {
        UserListingService.UpdateResult result = userListingService.applyEdit(chatId, session, value);
        if (result.status() == UserListingService.UpdateResult.Status.NOT_OWNER) {
            sendMessage(chatId, listingOwnershipDeniedText(chatId));
            return;
        }
        if (result.status() == UserListingService.UpdateResult.Status.INVALID_VALUE) {
            sendListingPrompt(chatId, session.field(), sellInvalid(chatId, session.field()));
            return;
        }
        if (result.status() != UserListingService.UpdateResult.Status.UPDATED) {
            return;
        }
        CarEntity car = result.car();
        userStateService.reset(chatId);

        sendMessage(chatId, listingUpdatedText(chatId));
        sendCarMessage(chatId, car, formatUserListing(chatId, car),
                keyboardFactory.userListingKeyboard(lang(chatId), car.getId(), car.getListingStatus()));
        notifyAdminsAboutUserListing(car);
    }

    private void handleAdminReview(Long adminChatId, String carIdValue, boolean approve) {
        if (!isAdmin(adminChatId)) {
            sendMessage(adminChatId, "Доступ до адмін-панелі заборонено.");
            return;
        }

        Long carId = parseLong(carIdValue);
        if (carId == null) {
            return;
        }

        UserListingService.ReviewResult result = userListingService.review(carId, approve);
        if (result.status() == UserListingService.ReviewResult.Status.NOT_FOUND) {
            return;
        }
        CarEntity car = result.car();
        if (result.status() == UserListingService.ReviewResult.Status.ALREADY_REVIEWED) {
            sendMessage(adminChatId, "Оголошення вже перевірено: " + formatListingStatus("uk", car.getListingStatus()));
            return;
        }
        sendMessage(adminChatId, approve ? "Схвалено." : "Відхилено.");
        if (car.getOwnerChatId() != null) {
            sendMessage(car.getOwnerChatId(), approve ? listingApprovedText(car.getOwnerChatId()) : listingRejectedText(car.getOwnerChatId()));
        }
    }

    private void notifyAdminsAboutUserListing(CarEntity car) {
        if (adminChatIds.isEmpty()) {
            log.warn("USER LISTING pending but no admins configured. carId={}", car.getId());
            return;
        }

        String text = """
                Нове оголошення користувача

                ID: %s
                Chat власника: %s
                Контакт: %s

                %s
                """.formatted(
                car.getId(),
                car.getOwnerChatId(),
                safe(car.getSellerContact()),
                formatUserListing("uk", car)
        );

        for (Long adminChatId : adminChatIds) {
            sendCarMessage(adminChatId, car, text, keyboardFactory.sellAdminReviewKeyboard(lang(adminChatId), car.getId()));
        }
    }

    private boolean isSellStep(BotStep step) {
        return step == BotStep.SELL_BRAND
                || step == BotStep.SELL_TITLE
                || step == BotStep.SELL_PRICE
                || step == BotStep.SELL_YEAR
                || step == BotStep.SELL_MILEAGE
                || step == BotStep.SELL_LOCATION
                || step == BotStep.SELL_FUEL_TYPE
                || step == BotStep.SELL_TRANSMISSION
                || step == BotStep.SELL_CAR_TYPE
                || step == BotStep.SELL_CONTACT
                || step == BotStep.SELL_DESCRIPTION
                || step == BotStep.SELL_PHOTO
                || step == BotStep.SELL_CONFIRM;
    }

    private boolean isSellMenuText(String text) {
        return text.replaceFirst("^🚗\\s*", "").matches("(?iu)продать(?: авто)?|продати(?: авто)?|prodat(?: auto)?|sell car");
    }

    private boolean isMyCarsMenuText(String text) {
        return text.replaceFirst("^📦\\s*", "").matches("(?iu)мои авто|мої авто|moje auta|my cars");
    }

    private boolean isSellStartCallback(String data) {
        return "sell_start".equals(data)
                || "sell".equals(data)
                || "/sell".equals(data);
    }

    private boolean isMyCarsCallback(String data) {
        return "sell_mycars".equals(data)
                || "mycars".equals(data)
                || "/mycars".equals(data);
    }

    private String sellPrompt(Long chatId, String field) {
        String lang = lang(chatId);
        return switch (field) {
            case "brand" -> switch (lang) {
                case "ru" -> "🚗 Продажа авто\n\nВведите марку, например: Skoda";
                case "uk" -> "🚗 Продаж авто\n\nВведіть марку, наприклад: Skoda";
                case "cs" -> "🚗 Prodej auta\n\nZadejte značku, např.: Skoda";
                default -> "🚗 Sell car\n\nEnter brand, for example: Skoda";
            };
            case "title" -> switch (lang) {
                case "ru" -> "Введите модель и короткое описание, например: Octavia 1.6 TDI Ambition";
                case "uk" -> "Введіть модель і короткий опис, наприклад: Octavia 1.6 TDI Ambition";
                case "cs" -> "Zadejte model a krátký popis, např.: Octavia 1.6 TDI Ambition";
                default -> "Enter model and short description, for example: Octavia 1.6 TDI Ambition";
            };
            case "price" -> switch (lang) {
                case "ru" -> "Введите цену в Kč, только число. Например: 250000";
                case "uk" -> "Введіть ціну в Kč, тільки число. Наприклад: 250000";
                case "cs" -> "Zadejte cenu v Kč, pouze číslo. Např.: 250000";
                default -> "Enter price in Kč, number only. Example: 250000";
            };
            case "year" -> switch (lang) {
                case "ru" -> "Введите год выпуска. Например: 2018";
                case "uk" -> "Введіть рік випуску. Наприклад: 2018";
                case "cs" -> "Zadejte rok výroby. Např.: 2018";
                default -> "Enter production year. Example: 2018";
            };
            case "mileage" -> switch (lang) {
                case "ru" -> "Введите пробег в км, только число. Например: 145000";
                case "uk" -> "Введіть пробіг у км, тільки число. Наприклад: 145000";
                case "cs" -> "Zadejte nájezd v km, pouze číslo. Např.: 145000";
                default -> "Enter mileage in km, number only. Example: 145000";
            };
            case "location" -> switch (lang) {
                case "ru" -> "Введите город или регион. Например: Praha";
                case "uk" -> "Введіть місто або регіон. Наприклад: Praha";
                case "cs" -> "Zadejte město nebo kraj. Např.: Praha";
                default -> "Enter city or region. Example: Praha";
            };
            case "fuel" -> switch (lang) {
                case "ru" -> "Введите топливо: petrol, diesel, hybrid, plugin, electric, lpg, cng";
                case "uk" -> "Введіть пальне: petrol, diesel, hybrid, plugin, electric, lpg, cng";
                case "cs" -> "Zadejte palivo: petrol, diesel, hybrid, plugin, electric, lpg, cng";
                default -> "Enter fuel: petrol, diesel, hybrid, plugin, electric, lpg, cng";
            };
            case "transmission" -> switch (lang) {
                case "ru" -> "Введите коробку: manual или automatic";
                case "uk" -> "Введіть коробку: manual або automatic";
                case "cs" -> "Zadejte převodovku: manual nebo automatic";
                default -> "Enter transmission: manual or automatic";
            };
            case "carType" -> switch (lang) {
                case "ru" -> "Введите кузов: hatchback, sedan, wagon, suv, minivan, coupe, cabrio, pickup";
                case "uk" -> "Введіть кузов: hatchback, sedan, wagon, suv, minivan, coupe, cabrio, pickup";
                case "cs" -> "Zadejte karoserii: hatchback, sedan, wagon, suv, minivan, coupe, cabrio, pickup";
                default -> "Enter body type: hatchback, sedan, wagon, suv, minivan, coupe, cabrio, pickup";
            };
            case "contact" -> switch (lang) {
                case "ru" -> "Введите контакт для покупателя: телефон или @username";
                case "uk" -> "Введіть контакт для покупця: телефон або @username";
                case "cs" -> "Zadejte kontakt pro kupujícího: telefon nebo @username";
                default -> "Enter buyer contact: phone or @username";
            };
            case "description" -> switch (lang) {
                case "ru" -> "Добавьте описание авто: состояние, комплектация, сервис, нюансы.";
                case "uk" -> "Додайте опис авто: стан, комплектація, сервіс, нюанси.";
                case "cs" -> "Přidejte popis auta: stav, výbava, servis, poznámky.";
                default -> "Add car description: condition, equipment, service, notes.";
            };
            case "photo" -> switch (lang) {
                case "ru" -> "Пришлите одно фото авто.";
                case "uk" -> "Надішліть одне фото авто.";
                case "cs" -> "Pošlete jednu fotku auta.";
                default -> "Send one car photo.";
            };
            default -> BotActions.cancel(lang(chatId));
        };
    }

    private String sellInvalid(Long chatId, String field) {
        String lang = lang(chatId);
        return switch (lang) {
            case "ru" -> "Не похоже на корректное значение. Попробуйте ещё раз.\n\n" + sellPrompt(chatId, field);
            case "uk" -> "Не схоже на коректне значення. Спробуйте ще раз.\n\n" + sellPrompt(chatId, field);
            case "cs" -> "To nevypadá jako správná hodnota. Zkuste to znovu.\n\n" + sellPrompt(chatId, field);
            default -> "This does not look valid. Try again.\n\n" + sellPrompt(chatId, field);
        };
    }

    private String sellSubmittedText(Long chatId) {
        return switch (lang(chatId)) {
            case "ru" -> "✅ Объявление отправлено на проверку. После одобрения оно появится в поиске.";
            case "uk" -> "✅ Оголошення надіслано на перевірку. Після схвалення воно зʼявиться в пошуку.";
            case "cs" -> "✅ Inzerát byl odeslán ke kontrole. Po schválení se objeví ve vyhledávání.";
            default -> "✅ Listing submitted for review. After approval it will appear in search.";
        };
    }

    private String sellCancelledText(Long chatId) {
        return switch (lang(chatId)) {
            case "ru" -> "Продажа отменена.";
            case "uk" -> "Продаж скасовано.";
            case "cs" -> "Prodej zrušen.";
            default -> "Sell flow cancelled.";
        };
    }

    private String myCarsEmptyText(Long chatId) {
        return switch (lang(chatId)) {
            case "ru" -> "У вас пока нет объявлений.";
            case "uk" -> "У вас поки немає оголошень.";
            case "cs" -> "Zatím nemáte žádné inzeráty.";
            default -> "You do not have listings yet.";
        };
    }

    private String listingRemovedText(Long chatId) {
        return switch (lang(chatId)) {
            case "ru" -> "Объявление снято с продажи.";
            case "uk" -> "Оголошення знято з продажу.";
            case "cs" -> "Inzerát byl stažen z prodeje.";
            default -> "Listing removed.";
        };
    }

    private String listingDeletedText(Long chatId) {
        return switch (lang(chatId)) {
            case "ru" -> "Объявление удалено.";
            case "uk" -> "Оголошення видалено.";
            case "cs" -> "Inzerát byl smazán.";
            default -> "Listing deleted.";
        };
    }

    private String listingOwnershipDeniedText(Long chatId) {
        return switch (lang(chatId)) {
            case "ru" -> "Это объявление принадлежит другому пользователю.";
            case "uk" -> "Це оголошення належить іншому користувачу.";
            case "cs" -> "Tento inzerát patří jinému uživateli.";
            default -> "This listing belongs to another user.";
        };
    }

    private String listingUpdatedText(Long chatId) {
        return switch (lang(chatId)) {
            case "ru" -> "✅ Объявление обновлено и отправлено на проверку.";
            case "uk" -> "✅ Оголошення оновлено й надіслано на перевірку.";
            case "cs" -> "✅ Inzerát byl upraven a odeslán ke kontrole.";
            default -> "✅ Listing updated and submitted for review.";
        };
    }

    private String editListingMenuText(Long chatId) {
        return switch (lang(chatId)) {
            case "ru" -> "Что изменить?";
            case "uk" -> "Що змінити?";
            case "cs" -> "Co chcete upravit?";
            default -> "What do you want to edit?";
        };
    }

    private String editListingPrompt(Long chatId, String field) {
        return switch (field) {
            case "title" -> sellPrompt(chatId, "title");
            case "price" -> sellPrompt(chatId, "price");
            case "year" -> sellPrompt(chatId, "year");
            case "mileage" -> sellPrompt(chatId, "mileage");
            case "location" -> sellPrompt(chatId, "location");
            case "contact" -> sellPrompt(chatId, "contact");
            case "description" -> sellPrompt(chatId, "description");
            case "fuel" -> sellPrompt(chatId, "fuel");
            case "transmission" -> sellPrompt(chatId, "transmission");
            case "carType" -> sellPrompt(chatId, "carType");
            case "photo" -> sellPrompt(chatId, "photo");
            default -> BotActions.cancel(lang(chatId));
        };
    }

    private String listingApprovedText(Long chatId) {
        return switch (lang(chatId)) {
            case "ru" -> "✅ Ваше объявление одобрено и появилось в поиске.";
            case "uk" -> "✅ Ваше оголошення схвалено і воно зʼявилося в пошуку.";
            case "cs" -> "✅ Váš inzerát byl schválen a je ve vyhledávání.";
            default -> "✅ Your listing was approved and is now searchable.";
        };
    }

    private String listingRejectedText(Long chatId) {
        return switch (lang(chatId)) {
            case "ru" -> "К сожалению, объявление отклонено модератором.";
            case "uk" -> "На жаль, оголошення відхилено модератором.";
            case "cs" -> "Inzerát byl bohužel zamítnut moderátorem.";
            default -> "The listing was rejected by moderator.";
        };
    }

    private String buildSellPreview(Long chatId, UserListingService.Draft draft) {
        return switch (lang(chatId)) {
            case "ru" -> "Проверьте объявление:\n\n" + formatSellDraft(chatId, draft);
            case "uk" -> "Перевірте оголошення:\n\n" + formatSellDraft(chatId, draft);
            case "cs" -> "Zkontrolujte inzerát:\n\n" + formatSellDraft(chatId, draft);
            default -> "Review listing:\n\n" + formatSellDraft(chatId, draft);
        };
    }

    private String formatSellDraft(Long chatId, UserListingService.Draft draft) {
        String lang = lang(chatId);
        return """
                🚗 %s

                💰 %s
                📍 %s
                📅 %s
                🛣 %s
                ⛽ %s
                ⚙️ %s
                🚙 %s
                ☎️ %s
                📷 %s
                """.formatted(
                buildUserListingTitle(draft),
                formatCzk(draft.priceValue),
                safe(draft.location),
                draft.year,
                safeMileage(draft.mileage),
                formatFuelTypeValue(lang, draft.fuelType),
                formatTransmissionValue(lang, draft.transmission),
                formatCarType(lang, draft.carType),
                safe(draft.sellerContact),
                draft.imageUrl == null || draft.imageUrl.isBlank() ? "-" : "OK"
        ).trim() + "\n" + listingDescriptionLabel(lang) + ": " + safeListingDescription(draft.description);
    }

    private String formatUserListing(Long chatId, CarEntity car) {
        return formatUserListing(lang(chatId), car);
    }

    private String formatUserListing(String lang, CarEntity car) {
        String status = car.getListingStatus() == null ? "ACTIVE" : car.getListingStatus();
        return """
                🚗 %s

                %s: %s
                💰 %s
                📍 %s
                📅 %s
                🛣 %s
                ⛽ %s
                ⚙️ %s
                🚙 %s
                ☎️ %s
                """.formatted(
                safe(car.getTitle()),
                listingStatusLabel(lang),
                formatListingStatus(lang, status),
                formatPrice(car),
                safe(car.getLocation()),
                car.getYear() == null ? "-" : car.getYear(),
                safeMileage(car.getMileage()),
                formatFuelTypeValue(lang, car.getFuelType()),
                formatTransmissionValue(lang, car.getTransmission()),
                formatCarType(lang, CarBodyType.forListing(car)),
                safe(car.getSellerContact())
        ).trim() + "\n" + listingDescriptionLabel(lang) + ": " + safeListingDescription(car.getDescription());
    }

    private String listingStatusLabel(String lang) {
        return switch (lang) {
            case "ru" -> "Статус";
            case "uk" -> "Статус";
            case "cs" -> "Stav";
            default -> "Status";
        };
    }

    private String listingDescriptionLabel(String lang) {
        return switch (lang) {
            case "ru" -> "Описание";
            case "uk" -> "Опис";
            case "cs" -> "Popis";
            default -> "Info";
        };
    }

    private String formatListingStatus(String lang, String status) {
        String normalized = status == null || status.isBlank() ? "ACTIVE" : status.trim().toUpperCase();
        return switch (normalized) {
            case "PENDING" -> switch (lang) {
                case "ru" -> "на проверке";
                case "uk" -> "на перевірці";
                case "cs" -> "čeká na kontrolu";
                default -> "pending";
            };
            case "REJECTED" -> switch (lang) {
                case "ru" -> "отклонено";
                case "uk" -> "відхилено";
                case "cs" -> "zamítnuto";
                default -> "rejected";
            };
            case "INACTIVE" -> switch (lang) {
                case "ru" -> "снято с продажи";
                case "uk" -> "знято з продажу";
                case "cs" -> "staženo z prodeje";
                default -> "removed";
            };
            default -> switch (lang) {
                case "ru" -> "активно";
                case "uk" -> "активне";
                case "cs" -> "aktivní";
                default -> "active";
            };
        };
    }

    private String safeListingDescription(String description) {
        String value = safe(description);
        if ("-".equals(value)) {
            return value;
        }
        return limitText(value.replaceAll("\\s+", " ").trim(), 350);
    }

    private String buildUserListingTitle(UserListingService.Draft draft) {
        String brand = draft.brand == null ? "" : draft.brand.trim();
        String title = draft.title == null ? "" : draft.title.trim();
        if (titleStartsWithBrand(title, brand)) {
            return limitText(removeLeadingDuplicatedBrand((formatBrandForTitle(brand) + " " + title).trim()), 240);
        }
        return limitText((formatBrandForTitle(brand) + " " + title).trim(), 240);
    }

    private String normalizeSellBrand(String value) {
        String normalized = limitText(value, 60).trim().toUpperCase().replaceAll("[^A-Z0-9 ]", "");
        return normalized.isBlank() ? "OTHER" : normalized.replace(' ', '_');
    }

    private String normalizeSellFuel(String value) {
        String v = value == null ? "" : value.trim().toLowerCase();
        if (v.contains("diesel") || v.contains("nafta") || v.contains("диз") || v.contains("дизель")) return "DIESEL";
        if (v.contains("plugin") || v.contains("plug") || v.contains("phev")) return "PLUGIN_HYBRID";
        if (v.contains("hybrid") || v.contains("гібр") || v.contains("гибр")) return "HYBRID";
        if (v.contains("electric") || v.contains("ev") || v.contains("елект") || v.contains("элект")) return "ELECTRIC";
        if (v.contains("lpg")) return "LPG";
        if (v.contains("cng")) return "CNG";
        if (v.contains("petrol") || v.contains("benzin") || v.contains("benz") || v.contains("бенз")) return "PETROL";
        return null;
    }

    private String normalizeSellTransmission(String value) {
        String v = value == null ? "" : value.trim().toLowerCase();
        if (v.contains("auto") || v.contains("dsg") || v.contains("авто")) return "AUTOMATIC";
        if (v.contains("manual") || v.contains("man") || v.contains("мех") || v.contains("мех")) return "MANUAL";
        return null;
    }

    private String normalizeSellCarType(String value) {
        String v = value == null ? "" : value.trim().toLowerCase();
        if (v.contains("suv") || v.contains("crossover") || v.contains("крос")) return "SUV";
        if (v.contains("wagon") || v.contains("kombi") || v.contains("combi") || v.contains("универс") || v.contains("універс")) return "WAGON";
        if (v.contains("sedan") || v.contains("седан")) return "SEDAN";
        if (v.contains("minivan") || v.contains("mpv") || v.contains("мінівен") || v.contains("минивен")) return "MINIVAN";
        if (v.contains("coupe") || v.contains("купе")) return "COUPE";
        if (v.contains("cabrio") || v.contains("кабр")) return "CABRIO";
        if (v.contains("pickup") || v.contains("pick-up") || v.contains("пикап") || v.contains("пікап")) return "PICKUP";
        if (v.contains("hatch") || v.contains("хетч")) return "HATCHBACK";
        return null;
    }

    private Integer parsePositiveInt(String value) {
        if (value == null) {
            return null;
        }
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(digits);
        } catch (Exception e) {
            return null;
        }
    }

    private Long parseLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private String limitText(String value, int maxLen) {
        if (value == null) {
            return "";
        }
        String normalized = value.replaceAll("\\s+", " ").trim();
        return normalized.length() <= maxLen ? normalized : normalized.substring(0, maxLen).trim();
    }

    private String formatCzk(Integer value) {
        if (value == null) {
            return "-";
        }
        return String.format("%,d Kč", value).replace(",", " ");
    }

    private void showCurrentFilter(Long chatId) {
        filterWorkflowService.finishEditing(chatId);
        UserFilterEntity filter = userFilterService.findByChatId(chatId).orElse(null);

        if (!userFilterService.isConfigured(filter)) {
            sendMessage(
                    chatId,
                    messages.get(lang(chatId), "filter.notConfigured"),
                    keyboardFactory.mainMenuKeyboard(lang(chatId))
            );
            return;
        }

        String lang = lang(chatId);

        String maxPrice = filter.getMaxPrice() == null
                ? messages.get(lang, "common.noLimit")
                : filter.getMaxPrice() + " Kč";

        String maxMileage = filter.getMaxMileage() == null
                ? messages.get(lang, "common.noLimit")
                : filter.getMaxMileage() + " km";

        String yearFrom = filter.getYearFrom() == null
                ? messages.get(lang, "common.notImportant")
                : filter.getYearFrom().toString();

        String text = """
            📋 %s

            %s: %s
            %s: %s
            %s: %s
            %s: %s
            %s: %s
            %s: %s
            %s: %s
            %s: %s
            %s: %s
            """.formatted(
                messages.get(lang, "summary.currentFilter") + " №" + filter.getFilterSlot(),
                messages.get(lang, "label.carType"), formatCarType(lang, filter.getCarType()),
                messages.get(lang, "label.brand"), formatBrand(lang, filter.getBrand()),
                messages.get(lang, "label.model"), formatModelQuery(lang, filter.getModelQuery()),
                messages.get(lang, "label.maxPrice"), maxPrice,
                messages.get(lang, "label.location"), formatLocation(lang, filter.getLocation()),
                messages.get(lang, "label.maxMileage"), maxMileage,
                messages.get(lang, "label.transmission"), formatTransmission(lang, filter.getTransmission()),
                messages.get(lang, "label.fuelType"), formatFuelType(lang, filter.getFuelType()),
                messages.get(lang, "label.yearFrom"), yearFrom
        );

        sendMessage(
                chatId,
                text,
                keyboardFactory.myFilterActionsKeyboard(lang)
        );
    }

    private void confirmResetFilter(Long chatId) {
        String lang = lang(chatId);

        sendMessage(
                chatId,
                "📋 №" + userFilterService.getOrCreate(chatId).getFilterSlot() + "\n" + resetConfirmText(lang),
                keyboardFactory.resetConfirmKeyboard(lang)
        );
    }

    private void showNotificationSettings(Long chatId) {
        TelegramSubscriberEntity subscriber = notificationSettingsService.settings(chatId);
        String lang = lang(chatId);

        sendMessage(
                chatId,
                notificationSettingsText(lang, subscriber),
                keyboardFactory.notificationSettingsKeyboard(lang, subscriber)
        );
    }

    private void resetFilter(Long chatId) {
        String currentLang = lang(chatId);

        userFilterService.clearFilter(chatId);
        userStateService.reset(chatId);

        UserFilterEntity filter = userFilterService.getOrCreate(chatId);
        filter.setLanguageCode(currentLang);
        userFilterService.save(filter);

        sendMessage(
                chatId,
                messages.get(lang(chatId), "filter.reset"),
                keyboardFactory.mainMenuKeyboard(lang(chatId))
        );

        startNewFilterSetup(chatId);
    }

    private String buildFilterSummary(UserFilterEntity filter) {
        String lang = filter.getLanguageCode() == null || filter.getLanguageCode().isBlank()
                ? "cs"
                : filter.getLanguageCode();

        return """
                %s

                %s

                %s: %s
                %s: %s
                %s: %s
                %s: %s
                %s: %s
                %s: %s
                %s: %s
                %s: %s
                %s: %s
                """.formatted(
                messages.get(lang, "filter.saved"),
                messages.get(lang, "summary.settings"),
                messages.get(lang, "label.carType"), formatCarType(lang, filter.getCarType()),
                messages.get(lang, "label.brand"), formatBrand(lang, filter.getBrand()),
                messages.get(lang, "label.model"), formatModelQuery(lang, filter.getModelQuery()),
                messages.get(lang, "label.maxPrice"), filter.getMaxPrice() == null ? messages.get(lang, "common.noLimit") : filter.getMaxPrice() + " Kč",
                messages.get(lang, "label.location"), formatLocation(lang, filter.getLocation()),
                messages.get(lang, "label.maxMileage"), filter.getMaxMileage() == null ? messages.get(lang, "common.noLimit") : filter.getMaxMileage() + " km",
                messages.get(lang, "label.transmission"), formatTransmission(lang, filter.getTransmission()),
                messages.get(lang, "label.fuelType"), formatFuelType(lang, filter.getFuelType()),
                messages.get(lang, "label.yearFrom"), filter.getYearFrom() == null ? messages.get(lang, "common.notImportant") : filter.getYearFrom().toString()
        );
    }

    private String resetConfirmText(String lang) {
        return switch (lang) {
            case "ru" -> """
                    Сбросить фильтр?

                    Текущие настройки поиска будут очищены.
                    """;
            case "uk" -> """
                    Скинути фільтр?

                    Поточні налаштування пошуку буде очищено.
                    """;
            case "cs" -> """
                    Resetovat filtr?

                    Aktuální nastavení hledání bude vymazáno.
                    """;
            default -> """
                    Reset filter?

                    Your current search settings will be cleared.
                    """;
        };
    }

    private String notificationSettingsText(String lang, TelegramSubscriberEntity subscriber) {
        boolean paused = subscriber != null && subscriber.isNotificationsPaused();
        String mode = subscriber == null || subscriber.getNotificationMode() == null
                ? "INSTANT"
                : subscriber.getNotificationMode();
        Integer limit = subscriber == null ? null : subscriber.getDailyNotificationLimit();
        Integer sentToday = subscriber == null || subscriber.getNotificationsSentToday() == null
                ? 0
                : subscriber.getNotificationsSentToday();

        String status = switch (lang) {
            case "ru" -> paused ? "на паузе" : "активны";
            case "uk" -> paused ? "на паузі" : "активні";
            case "cs" -> paused ? "pozastaveno" : "aktivní";
            default -> paused ? "paused" : "active";
        };

        String modeLabel = switch (lang) {
            case "ru" -> "DIGEST".equalsIgnoreCase(mode) ? "дайджест" : "сразу";
            case "uk" -> "DIGEST".equalsIgnoreCase(mode) ? "дайджест" : "одразу";
            case "cs" -> "DIGEST".equalsIgnoreCase(mode) ? "souhrn" : "ihned";
            default -> "DIGEST".equalsIgnoreCase(mode) ? "digest" : "instant";
        };

        String limitLabel = limit == null
                ? switch (lang) {
                    case "ru" -> "без лимита";
                    case "uk" -> "без ліміту";
                    case "cs" -> "bez limitu";
                    default -> "no limit";
                }
                : limit + " / day";

        return switch (lang) {
            case "ru" -> """
                    🔔 Уведомления

                    Статус: %s
                    Режим: %s
                    Лимит: %s
                    Сегодня отправлено: %s
                    """.formatted(status, modeLabel, limitLabel, sentToday);
            case "uk" -> """
                    🔔 Сповіщення

                    Статус: %s
                    Режим: %s
                    Ліміт: %s
                    Сьогодні надіслано: %s
                    """.formatted(status, modeLabel, limitLabel, sentToday);
            case "cs" -> """
                    🔔 Upozornění

                    Stav: %s
                    Režim: %s
                    Limit: %s
                    Dnes odesláno: %s
                    """.formatted(status, modeLabel, limitLabel, sentToday);
            default -> """
                    🔔 Notifications

                    Status: %s
                    Mode: %s
                    Limit: %s
                    Sent today: %s
                    """.formatted(status, modeLabel, limitLabel, sentToday);
        };
    }

    private String buildFilterProgress(UserFilterEntity filter) {
        String lang = filter.getLanguageCode() == null || filter.getLanguageCode().isBlank()
                ? "cs"
                : filter.getLanguageCode();

        StringBuilder sb = new StringBuilder();
        sb.append(messages.get(lang, "summary.currentFilter")).append(":\n");

        if (filter.getCarType() != null && !filter.getCarType().isBlank()) {
            sb.append(messages.get(lang, "label.carType"))
                    .append(": ")
                    .append(formatCarType(lang, filter.getCarType()))
                    .append("\n");
        }

        if (filter.getBrand() != null && !filter.getBrand().isBlank()) {
            sb.append(messages.get(lang, "label.brand"))
                    .append(": ")
                    .append(formatBrand(lang, filter.getBrand()))
                    .append("\n");
        }

        if (filter.getModelQuery() != null && !filter.getModelQuery().isBlank()) {
            sb.append(messages.get(lang, "label.model"))
                    .append(": ")
                    .append(filter.getModelQuery().trim())
                    .append("\n");
        }

        if (filter.getMaxPrice() != null) {
            sb.append(messages.get(lang, "label.maxPrice"))
                    .append(": ")
                    .append(filter.getMaxPrice())
                    .append(" Kč\n");
        }

        if (filter.getLocation() != null && !filter.getLocation().isBlank()) {
            sb.append(messages.get(lang, "label.location"))
                    .append(": ")
                    .append(formatLocation(lang, filter.getLocation()))
                    .append("\n");
        }

        if (filter.getMaxMileage() != null) {
            sb.append(messages.get(lang, "label.maxMileage"))
                    .append(": ")
                    .append(filter.getMaxMileage())
                    .append(" km\n");
        }

        if (filter.getTransmission() != null && !filter.getTransmission().isBlank()) {
            sb.append(messages.get(lang, "label.transmission"))
                    .append(": ")
                    .append(formatTransmission(lang, filter.getTransmission()))
                    .append("\n");
        }

        if (filter.getFuelType() != null && !filter.getFuelType().isBlank()) {
            sb.append(messages.get(lang, "label.fuelType"))
                    .append(": ")
                    .append(formatFuelType(lang, filter.getFuelType()))
                    .append("\n");
        }

        if (filter.getYearFrom() != null) {
            sb.append(messages.get(lang, "label.yearFrom"))
                    .append(": ")
                    .append(filter.getYearFrom())
                    .append("\n");
        }

        return sb.toString().trim();
    }

    private String buildCarTypeSelectionText(Long chatId, String rawCarTypes) {
        String lang = lang(chatId);
        Set<String> selected = parseValues(rawCarTypes);

        if (selected.isEmpty()) {
            return messages.get(lang, "carType.choose");
        }

        String joined = selected.stream()
                .map(value -> messages.getOrDefault(lang, "carType." + value, value))
                .reduce((a, b) -> a + ", " + b)
                .orElse(messages.get(lang, "common.any"));

        return messages.get(lang, "carType.selected") + "\n\n" + joined;
    }

    private String buildBrandSelectionText(Long chatId, Set<String> selected) {
        String lang = lang(chatId);

        if (selected.isEmpty()) {
            return messages.get(lang, "brand.choose");
        }

        String brands = selected.stream()
                .map(value -> messages.getOrDefault(lang, "brand." + value, value))
                .reduce((a, b) -> a + ", " + b)
                .orElse("-");

        return messages.get(lang, "brand.selected") + "\n\n" + brands;
    }

    private Set<String> parseValues(String raw) {
        Set<String> result = new LinkedHashSet<>();

        if (raw == null || raw.isBlank()) {
            return result;
        }

        for (String part : raw.split(",")) {
            String value = part.trim();
            if (!value.isBlank()) {
                result.add(value);
            }
        }

        return result;
    }

    private String joinValues(Set<String> values) {
        return String.join(",", values);
    }

    private void sendCarMessage(Long chatId, CarEntity car, InlineKeyboardMarkup keyboard) {
        sendCarMessage(
                chatId,
                car,
                formatCar(chatId, car, null, null),
                keyboard
        );
    }

    private void sendCarMessage(Long chatId, CarEntity car, String text, InlineKeyboardMarkup keyboard) {
        telegramDeliveryService.sendCarCard(chatId, car, text, keyboard);
    }

    private void sendMessage(Long chatId, String text) {
        telegramDeliveryService.sendText(chatId, text, null);
    }

    private boolean filterAction(String data) {
        return data != null && (data.matches("(myfilter_|wizard_back:|model_query:|car_type:|brand:|brand_other:|brand_page:|max_price:|location:|mileage:|transmission:|fuel_type:|year_from:|edit_field:).*")
                || botInputParser.legacyEditField(data) != null);
    }

    private void bindFilterButtons(Long chatId, InlineKeyboardMarkup keyboard) {
        if (keyboard == null) return;
        String prefix = null;
        for (var row : keyboard.getKeyboard()) {
            for (var button : row) {
                if (!filterAction(button.getCallbackData())) continue;
                if (prefix == null) prefix = "f" + userFilterService.getOrCreate(chatId).getFilterSlot() + ":";
                button.setCallbackData(prefix + button.getCallbackData());
            }
        }
    }

    private void sendMessage(Long chatId, String text, InlineKeyboardMarkup keyboard) {
        bindFilterButtons(chatId, keyboard);
        telegramDeliveryService.sendText(chatId, text, keyboard);
    }

    private void sendMessage(Long chatId, String text, ReplyKeyboard keyboard) {
        telegramDeliveryService.sendText(chatId, text, keyboard);
    }

    private void editMessageTextAndKeyboard(Long chatId,
                                            Integer messageId,
                                            String text,
                                            InlineKeyboardMarkup keyboard) {
        bindFilterButtons(chatId, keyboard);
        try {
            EditMessageText editText = EditMessageText.builder()
                    .chatId(chatId.toString())
                    .messageId(messageId)
                    .text(text)
                    .replyMarkup(keyboard)
                    .build();

            telegramClient.execute(editText);
        } catch (Exception e) {
            try {
                EditMessageReplyMarkup editMarkup = EditMessageReplyMarkup.builder()
                        .chatId(chatId.toString())
                        .messageId(messageId)
                        .replyMarkup(keyboard)
                        .build();

                telegramClient.execute(editMarkup);
            } catch (Exception ignored) {
            }
        }
    }

    private void answerCallback(String callbackId) {
        AnswerCallbackQuery answer = AnswerCallbackQuery.builder()
                .callbackQueryId(callbackId)
                .build();

        try {
            telegramClient.execute(answer);
        } catch (Exception e) {
            log.warn("Could not acknowledge Telegram callback type={}", e.getClass().getSimpleName());
        }
    }

    private String resolveLanguageCode(String telegramLanguageCode) {
        if (telegramLanguageCode == null || telegramLanguageCode.isBlank()) {
            return "cs";
        }

        return switch (telegramLanguageCode.toLowerCase()) {
            case "ru" -> "ru";
            case "uk", "ua" -> "uk";
            case "cs", "cz" -> "cs";
            default -> "en";
        };
    }

    private String lang(Long chatId) {
        UserFilterEntity filter = userFilterService.primary(chatId);
        return filter.getLanguageCode() == null || filter.getLanguageCode().isBlank()
                ? "cs"
                : filter.getLanguageCode();
    }

    private void saveLanguage(Long chatId, String languageCode) {
        UserFilterEntity filter = userFilterService.primary(chatId);
        filter.setLanguageCode(languageCode);
        userFilterService.save(filter);
    }

    private String formatCar(Long chatId, CarEntity car, Integer current, Integer total) {
        String lang = lang(chatId);

        String title = formatTitle(car.getTitle());
        String price = formatPrice(car);
        String location = safeOrNull(car.getLocation());
        String year = safeYear(car.getYear());
        String mileage = safeMileage(car.getMileage());
        String fuel = formatFuelTypeValue(lang, car.getFuelType());
        String transmission = formatTransmissionValue(lang, car.getTransmission());
        String source = formatSource(car.getSource());
        String freshness = formatFreshness(lang, car.getCreatedAt());

        StringBuilder sb = new StringBuilder();

        sb.append("🚗 ").append(title).append("\n\n");

        if (price != null) {
            sb.append("💰 ").append(price).append("\n");
        }

        if (year != null || mileage != null) {
            sb.append("📅 ").append(year != null ? year : "-")
                    .append(" | 🛣 ").append(mileage != null ? mileage : "-")
                    .append("\n");
        }

        if (fuel != null || transmission != null) {
            sb.append("⛽ ").append(fuel != null ? fuel : "-")
                    .append(" | ⚙️ ").append(transmission != null ? transmission : "-")
                    .append("\n");
        }

        if (location != null) {
            sb.append("📍 ").append(location).append("\n");
        }

        if (source != null) {
            sb.append("🌐 ").append(source).append("\n");
        }

        if ("USER".equalsIgnoreCase(car.getSource()) && car.getSellerContact() != null && !car.getSellerContact().isBlank()) {
            sb.append("☎️ ").append(car.getSellerContact().trim()).append("\n");
        }

        appendUserListingDescription(sb, lang, car);

        if (freshness != null) {
            sb.append("🕒 ").append(freshness).append("\n");
        }

        if (current != null && total != null && total > 0) {
            sb.append("\n📊 ").append(current).append(" / ").append(total);
        }

        return sb.toString().trim();
    }

    private void appendUserListingDescription(StringBuilder sb, String lang, CarEntity car) {
        if (!"USER".equalsIgnoreCase(car.getSource())) {
            return;
        }

        String description = safeListingDescription(car.getDescription());
        if ("-".equals(description)) {
            return;
        }

        sb.append("📝 ").append(listingDescriptionLabel(lang)).append(": ").append(description).append("\n");
    }

    private String formatTitle(String rawTitle) {
        String normalized = rawTitle == null ? null : removeLeadingDuplicatedBrand(rawTitle);
        return carCardFormatter.formatTitle(normalized);
    }

    private boolean titleStartsWithBrand(String title, String brand) {
        if (title == null || title.isBlank() || brand == null || brand.isBlank()) {
            return false;
        }
        String normalizedTitleBrand = normalizeBrandWord(title.split("\\s+", 2)[0]);
        String normalizedBrand = normalizeBrandWord(brand);
        return !normalizedBrand.isBlank() && normalizedBrand.equals(normalizedTitleBrand);
    }

    private String removeLeadingDuplicatedBrand(String title) {
        if (title == null || title.isBlank()) {
            return title;
        }

        String[] parts = title.split("\\s+", 3);
        if (parts.length < 2) {
            return title;
        }

        String firstBrand = normalizeBrandWord(parts[0]);
        String secondBrand = normalizeBrandWord(parts[1]);
        if (firstBrand.isBlank() || !firstBrand.equals(secondBrand)) {
            return title;
        }

        String rest = parts.length == 3 ? " " + parts[2] : "";
        return formatBrandForTitle(firstBrand) + rest;
    }

    private String normalizeBrandWord(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }

        String normalized = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('_', ' ')
                .replaceAll("[^A-Za-z0-9]", "")
                .toUpperCase();

        if (normalized.startsWith("SKOD")) {
            return "SKODA";
        }

        return normalized;
    }

    private String formatBrandForTitle(String brand) {
        String normalized = normalizeBrandWord(brand);
        if ("SKODA".equals(normalized)) {
            return "Škoda";
        }
        if ("BMW".equals(normalized) || "BYD".equals(normalized) || "MG".equals(normalized) || "DS".equals(normalized)) {
            return normalized;
        }
        if (brand == null || brand.isBlank()) {
            return "";
        }

        String cleaned = brand.replace('_', ' ').replaceAll("\\s+", " ").trim().toLowerCase();
        StringBuilder result = new StringBuilder();
        for (String word : cleaned.split(" ")) {
            if (word.isBlank()) {
                continue;
            }
            if (!result.isEmpty()) {
                result.append(" ");
            }
            result.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return result.toString();
    }

    private String formatPrice(CarEntity car) {
        return carCardFormatter.formatPrice(car);
    }

    private String formatSource(String source) {
        return carCardFormatter.formatSource(source);
    }

    private String formatAdminSource(String source) {
        if (source != null && source.trim().toUpperCase().contains("USER")) {
            return "Користувачі AutoCZ";
        }

        return formatSource(source);
    }

    private String formatFreshness(String lang, LocalDateTime createdAt) {
        return carCardFormatter.formatFreshness(lang, createdAt);
    }

    private String safeYear(Integer year) {
        return year == null ? null : year.toString();
    }

    private String safeMileage(Integer mileage) {
        if (mileage == null) {
            return null;
        }
        return String.format("%,d km", mileage).replace(",", " ");
    }

    private String formatTransmissionValue(String lang, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return messages.getOrDefault(lang, "transmission." + value, value);
    }

    private String formatFuelTypeValue(String lang, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return messages.getOrDefault(lang, "fuelType." + value, value);
    }

    private String formatCarType(String lang, String value) {
        if (value == null || value.isBlank() || "ANY".equalsIgnoreCase(value)) {
            return messages.get(lang, "common.any");
        }

        String[] parts = value.split(",");
        StringBuilder result = new StringBuilder();

        for (String part : parts) {
            String carType = part.trim();
            if (carType.isBlank()) {
                continue;
            }

            if (!result.isEmpty()) {
                result.append(", ");
            }

            result.append(messages.getOrDefault(lang, "carType." + carType, carType));
        }

        return result.isEmpty() ? messages.get(lang, "common.any") : result.toString();
    }

    private String formatBrand(String lang, String value) {
        if (value == null || value.isBlank() || "ANY".equals(value)) {
            return messages.get(lang, "common.any");
        }

        String[] parts = value.split(",");
        StringBuilder result = new StringBuilder();

        for (String part : parts) {
            String brand = part.trim();
            if (brand.isBlank()) {
                continue;
            }

            if (!result.isEmpty()) {
                result.append(", ");
            }

            result.append(messages.getOrDefault(lang, "brand." + brand, brand));
        }

        return result.isEmpty() ? messages.get(lang, "common.any") : result.toString();
    }

    private String formatModelQuery(String lang, String value) {
        if (value == null || value.isBlank()) {
            return messages.get(lang, "common.any");
        }

        return value.trim();
    }

    private String formatTransmission(String lang, String value) {
        if (value == null || value.isBlank() || "ANY".equals(value)) {
            return messages.get(lang, "common.any");
        }
        return messages.getOrDefault(lang, "transmission." + value, value);
    }

    private String formatFuelType(String lang, String value) {
        if (value == null || value.isBlank() || "ANY".equals(value)) {
            return messages.get(lang, "common.any");
        }
        return messages.getOrDefault(lang, "fuelType." + value, value);
    }

    private String formatLocation(String lang, String value) {
        if (value == null || value.isBlank() || "ANY".equals(value)) {
            return messages.get(lang, "common.any");
        }
        return messages.getOrDefault(lang, "location." + value, value);
    }

    private String safe(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private String safeOrNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private void handleAdmin(Long chatId) {

        if (!isAdmin(chatId)) {
            sendMessage(chatId, "⛔ Доступ до адмін-панелі заборонено.");
            return;
        }

        LocalDateTime last24h = LocalDateTime.now().minusHours(24);
        AdminDashboardService.DashboardData dashboard = adminDashboardService.dashboard(last24h);

        String sourcesTotal = formatSourceStats(dashboard.sourcesTotal());
        String sourcesLast24h = formatSourceStats(dashboard.sourcesLast24h());
        String parserDiagnostics = buildParserDiagnostics();
        String filterDiagnostics = buildAdminFilterDiagnostics(chatId, last24h);

        List<CarEntity> latestCars = dashboard.latestCars();

        StringBuilder latest = new StringBuilder();

        if (latestCars.isEmpty()) {
            latest.append("—");
        } else {
            for (CarEntity car : latestCars) {
                latest.append("• ")
                        .append(formatAdminSource(car.getSource()))
                        .append(" — ")
                        .append(formatTitleForAdmin(car.getTitle()))
                        .append("\n");
            }
        }

        String text = """
        🛠 Адмін-панель

        ✅ Статус бота: працює

        👥 Користувачів усього: %d
        🔔 Активних підписок: %d
        ⭐ Збережено в обраному: %d

        🚗 Авто в базі: %d
        🆕 Нових за 24 год: %d
        🧾 Оголошень користувачів на перевірці: %d

        📦 Усього за джерелами:
        %s

        🕒 За джерелами за 24 год:
        %s

        🧾 Останні авто:
        %s
        """.formatted(
                dashboard.usersTotal(),
                dashboard.usersActive(),
                dashboard.favoritesTotal(),
                dashboard.totalCars(),
                dashboard.newLast24h(),
                dashboard.pendingUserListings(),
                sourcesTotal,
                sourcesLast24h,
                latest.toString().trim()
        );

        text = text
                + "\n\nОстанній запуск планувальника:\n"
                + parserDiagnostics
                + "\n\nДіагностика твого фільтра:\n"
                + filterDiagnostics;

        sendMessage(chatId, text, BotActions.dashboard(lang(chatId)));
        sendPendingUserListings(chatId);
    }

    private void handleAdminOwnerList(Long chatId) {
        if (!isAdmin(chatId)) {
            sendMessage(chatId, "Доступ до адмін-панелі заборонено.");
            return;
        }

        AdminDashboardService.OwnerListings ownerListings = adminDashboardService.ownerListings();
        List<CarEntity> cars = ownerListings.cars();
        if (cars.isEmpty()) {
            sendMessage(chatId, "Оголошень користувачів не знайдено.");
            return;
        }

        sendMessage(chatId, """
                Оголошення користувачів:
                - усього: %d
                - показано останніх: %d
                - у списку: на перевірці=%d, активні=%d, відхилені=%d, неактивні=%d
                """.formatted(ownerListings.total(), cars.size(), ownerListings.pending(), ownerListings.active(),
                ownerListings.rejected(), ownerListings.inactive()).trim());

        for (CarEntity car : cars) {
            InlineKeyboardMarkup keyboard = "PENDING".equalsIgnoreCase(car.getListingStatus())
                    ? keyboardFactory.sellAdminReviewKeyboard(lang(chatId), car.getId())
                    : null;
            sendCarMessage(chatId, car, formatAdminUserListing(car), keyboard);
        }
    }

    private String parserQuality(LocalDateTime since, String lang) {
        var groups = carRepository.findAllByListingStatusAndCreatedAtAfterOrderByCreatedAtDesc("ACTIVE", since)
                .stream().filter(car -> car.getSource() != null && !"USER".equals(car.getSource()))
                .collect(java.util.stream.Collectors.groupingBy(CarEntity::getSource, java.util.TreeMap::new,
                        java.util.stream.Collectors.toList()));
        var text = new StringBuilder(BotActions.label(lang, "📊 Качество данных за 24 часа\nНовые активные авто со всеми полями / всего", "📊 Якість даних за 24 години\nНові активні авто з усіма полями / усього", "📊 Kvalita dat za 24 hodin\nNová aktivní auta s úplnými údaji / celkem", "📊 Data quality over 24 hours\nNew active cars with all fields / total"));
        groups.forEach((source, cars) -> {
            int complete = 0;
            var missing = new java.util.TreeMap<String, Integer>();
            for (var car : cars) {
                var fields = missingFilterFields(car, lang);
                if (fields.isEmpty()) complete++;
                fields.forEach(field -> missing.merge(field, 1, Integer::sum));
            }
            text.append("\n• ").append(formatAdminSource(source)).append(" — ").append(complete)
                    .append("/").append(cars.size()).append(" (").append(Math.round(100.0 * complete / cars.size())).append("%)");
            if (!missing.isEmpty()) {
                text.append(BotActions.label(lang, "\n  Не хватает: ", "\n  Бракує: ", "\n  Chybí: ", "\n  Missing: ")).append(missing.entrySet().stream()
                        .map(e -> e.getKey() + " " + e.getValue() + " (" + Math.round(100.0 * e.getValue() / cars.size()) + "%)").collect(java.util.stream.Collectors.joining(", ")));
            }
        });
        if (groups.isEmpty()) text.append(BotActions.label(lang, "\nНет новых авто", "\nНемає нових авто", "\nŽádná nová auta", "\nNo new cars"));
        var links = carRepository.linkSummary(java.time.OffsetDateTime.now().minusHours(24));
        if (!links.isEmpty()) {
            text.append(BotActions.label(lang, "\n\n🔗 Последняя проверка каждой ссылки за 24 ч", "\n\n🔗 Остання перевірка кожного посилання за 24 год", "\n\n🔗 Poslední kontrola každého odkazu za 24 h", "\n\n🔗 Latest check per link in 24 hours"));
            for (var row : links) {
                text.append("\n• ").append(formatAdminSource(row.getSource())).append(BotActions.label(lang, " — проверено ", " — перевірено ", " — zkontrolováno ", " — checked "))
                        .append(row.getTotal()).append(BotActions.label(lang, ", с ценой ", ", з ціною ", ", s cenou ", ", priced ")).append(row.getVerified())
                        .append(BotActions.label(lang, ", снято ", ", знято ", ", staženo ", ", removed ")).append(row.getExpired());
            }
        }
        return text.toString();
    }

    private void handleAdminIncomplete(Long chatId) {
        String lang = lang(chatId);
        if (!isAdmin(chatId)) {
            sendMessage(chatId, BotActions.label(lang, "Доступ запрещён.", "Доступ до адмін-панелі заборонено.", "Přístup odepřen.", "Access denied."));
            return;
        }

        var since = LocalDateTime.now().minusHours(24);
        sendMessage(chatId, parserQuality(since, lang));
        AdminDashboardService.IncompleteCars incomplete = adminDashboardService.incompleteFilterCars(since);
        if (incomplete.cars().isEmpty()) {
            sendMessage(chatId, BotActions.label(lang, "✅ У всех авто заполнены поля фильтра.", "✅ Авто з неповними даними фільтрів не знайдено.", "✅ U všech aut jsou údaje pro filtry úplné.", "✅ All cars have complete filter data."));
            return;
        }

        StringBuilder text = new StringBuilder(BotActions.label(lang, "🧩 Авто с неполными данными фильтра\n", "🧩 Авто з неповними даними фільтрів\n", "🧩 Auta s neúplnými údaji pro filtry\n", "🧩 Cars with missing filter data\n"))
                .append(BotActions.label(lang, "За последние 24 ч: ", "За останні 24 год: ", "Za posledních 24 h: ", "Last 24 hours: ")).append(incomplete.total())
                .append(BotActions.label(lang, " · последние авто (до 30)\n\n", " · показано останні авто (до 30):\n\n", " · nejnovější auta (až 30)\n\n", " · up to 30 latest cars\n\n"));

        for (CarEntity car : incomplete.cars()) {
            String entry = "• " + formatAdminSource(car.getSource()) + " — " + formatTitleForAdmin(car.getTitle())
                    + BotActions.label(lang, "\n  не хватает: ", "\n  бракує: ", "\n  chybí: ", "\n  missing: ") + String.join(", ", missingFilterFields(car, lang))
                    + "\n  " + car.getUrl() + "\n\n";
            if (text.length() + entry.length() > 3_800) {
                sendMessage(chatId, text.toString().trim());
                text.setLength(0);
            }
            text.append(entry);
        }

        sendMessage(chatId, text.toString().trim());
    }

    private List<String> missingFilterFields(CarEntity car, String lang) {
        List<String> missing = new ArrayList<>();
        if (safeOrNull(car.getBrand()) == null) missing.add(BotActions.label(lang, "марка", "марка", "značka", "make"));
        if (safeOrNull(CarBodyType.forListing(car)) == null) missing.add(BotActions.label(lang, "кузов", "кузов", "karoserie", "body"));
        if (safeOrNull(car.getFuelType()) == null) missing.add(BotActions.label(lang, "топливо", "паливо", "palivo", "fuel"));
        if (safeOrNull(car.getTransmission()) == null) missing.add(BotActions.label(lang, "коробка", "коробка", "převodovka", "transmission"));
        if (car.getYear() == null) missing.add(BotActions.label(lang, "год", "рік", "rok", "year"));
        if (car.getMileage() == null) missing.add(BotActions.label(lang, "пробег", "пробіг", "nájezd", "mileage"));
        if (safeOrNull(car.getLocation()) == null) missing.add(BotActions.label(lang, "место", "локація", "lokalita", "location"));
        return missing;
    }

    private String buildParserDiagnostics() {
        LocalDateTime lastRunAt = parserRunStatsService.getLastRunAt();

        if (lastRunAt == null) {
            return "- з моменту запуску застосунку парсери ще не запускалися";
        }

        StringBuilder builder = new StringBuilder();
        boolean running = parserRunStatsService.isRunning();
        LocalDateTime finishedAt = parserRunStatsService.getLastFinishedAt();

        builder.append("- статус: ")
                .append(running ? "працює (цифри ще неповні)" : "завершено")
                .append("\n");
        builder.append("- останній старт: ").append(lastRunAt.withNano(0)).append("\n");
        if (finishedAt != null) {
            builder.append("- останнє завершення: ").append(finishedAt.withNano(0)).append("\n");
        }
        builder.append("- оброблено унікальних: ").append(parserRunStatsService.getTotalParsedUnique()).append("\n");
        builder.append("- нових збережено: ").append(parserRunStatsService.getTotalSaved()).append("\n");

        Map<String, ParserRunStatsService.ParserStats> stats = parserRunStatsService.getParserStats();
        if (stats == null || stats.isEmpty()) {
            return builder.toString().trim();
        }

        for (Map.Entry<String, ParserRunStatsService.ParserStats> entry : stats.entrySet()) {
            ParserRunStatsService.ParserStats stat = entry.getValue();
            builder.append("- ")
                    .append(formatAdminSource(entry.getKey()))
                    .append(": отримано=")
                    .append(stat.returned())
                    .append(", оброблено=")
                    .append(stat.added())
                    .append(", збережено=")
                    .append(stat.saved())
                    .append(", дублікати=")
                    .append(stat.duplicatesSkipped())
                    .append(", некоректні=")
                    .append(stat.invalidSkipped());

            if (stat.failed()) {
                builder.append(", ПОМИЛКА");
            }

            builder.append("\n");
        }

        return builder.toString().trim();
    }

    private String buildAdminFilterDiagnostics(Long chatId, LocalDateTime since) {
        UserFilterEntity filter = userFilterService.findByChatId(chatId).orElse(null);
        if (!userFilterService.isConfigured(filter)) {
            return "- активний фільтр не налаштовано";
        }

        List<CarEntity> recentCars = carRepository.findAllByListingStatusAndCreatedAtAfterOrderByCreatedAtDesc("ACTIVE", since);
        long matched = recentCars.stream()
                .filter(car -> carFilterMatcher.matches(car, filter))
                .count();

        StringBuilder builder = new StringBuilder();
        builder.append("- активний фільтр: ")
                .append("марка=").append(safe(filter.getBrand()))
                .append(", модель=").append(safe(filter.getModelQuery()))
                .append(", тип=").append(safe(filter.getCarType()))
                .append(", макс. ціна=").append(filter.getMaxPrice() == null ? "-" : filter.getMaxPrice())
                .append(", локація=").append(safe(filter.getLocation()))
                .append(", макс. пробіг=").append(filter.getMaxMileage() == null ? "-" : filter.getMaxMileage())
                .append(", пальне=").append(safe(filter.getFuelType()))
                .append(", коробка=").append(safe(filter.getTransmission()))
                .append(", рік від=").append(filter.getYearFrom() == null ? "-" : filter.getYearFrom())
                .append("\n");
        builder.append("- нових ACTIVE авто за 24 год: ").append(recentCars.size()).append("\n");
        builder.append("- збігів із твоїм фільтром за 24 год: ").append(matched);

        return builder.toString();
    }

    private void sendPendingUserListings(Long adminChatId) {
        List<CarEntity> pendingCars = adminDashboardService.pendingListings();
        if (pendingCars.isEmpty()) {
            return;
        }

        sendMessage(adminChatId, "Оголошення користувачів на перевірці:");
        for (CarEntity car : pendingCars) {
            sendCarMessage(
                    adminChatId,
                    car,
                    formatUserListing("uk", car),
                    keyboardFactory.sellAdminReviewKeyboard(lang(adminChatId), car.getId())
            );
        }
    }

    private String formatAdminUserListing(CarEntity car) {
        return """
                Оголошення користувача

                ID: %s
                Chat власника: %s
                Username власника: %s
                Контакт: %s
                Створено: %s

                %s
                """.formatted(
                car.getId(),
                car.getOwnerChatId() == null ? "-" : car.getOwnerChatId(),
                safe(car.getSellerUsername()),
                safe(car.getSellerContact()),
                car.getCreatedAt() == null ? "-" : car.getCreatedAt().withNano(0),
                formatUserListing("uk", car)
        ).trim();
    }

    private String formatSourceStats(List<CarRepository.SourceCount> stats) {
        if (stats == null || stats.isEmpty()) {
            return "—";
        }

        StringBuilder builder = new StringBuilder();
        for (CarRepository.SourceCount stat : stats) {
            builder.append("• ")
                    .append(formatSource(stat.getSource()))
                    .append(": ")
                    .append(stat.getTotal())
                    .append("\n");
        }
        return builder.toString().trim();
    }

    private boolean isAdmin(Long chatId) {
        return chatId != null && adminChatIds.contains(chatId);
    }

    private Set<Long> parseAdminChatIds(String raw) {
        Set<Long> result = new LinkedHashSet<>();

        if (raw == null || raw.isBlank()) {
            return result;
        }

        for (String part : raw.split("[,;\\s]+")) {
            try {
                result.add(Long.parseLong(part.trim()));
            } catch (Exception ignored) {
            }
        }

        return result;
    }

    private String formatTitleForAdmin(String title) {
        if (title == null || title.isBlank()) {
            return "-";
        }

        String cleaned = title.replaceAll("\\s+", " ").trim();

        if (cleaned.length() <= 45) {
            return cleaned;
        }

        return cleaned.substring(0, 42).trim() + "...";
    }

}
