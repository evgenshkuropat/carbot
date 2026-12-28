package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import com.yourapp.carbot.entity.TelegramSubscriberEntity;
import com.yourapp.carbot.entity.UserFilterEntity;
import com.yourapp.carbot.i18n.MessageService;
import com.yourapp.carbot.repository.TelegramSubscriberRepository;
import com.yourapp.carbot.repository.UserFilterRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.text.Normalizer;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class CarNotificationService {

    private static final Logger log =
            LoggerFactory.getLogger(CarNotificationService.class);

    private static final String PLACEHOLDER_IMAGE_PATH = "static/images/no-car-photo.jpg";
    private static final int MAX_CAPTION_LENGTH = 900;
    private static final int MAX_MESSAGE_LENGTH = 3500;

    private final TelegramSubscriberRepository subscriberRepository;
    private final UserFilterRepository userFilterRepository;
    private final CarFilterMatcher carFilterMatcher;
    private final CarImageDownloadService carImageDownloadService;
    private final CarCardFormatter carCardFormatter;
    private final TelegramDeliveryService telegramDeliveryService;
    private final TelegramClient telegramClient;
    private final MessageService messages;

    private final NotificationQueue queue;

    public CarNotificationService(
            NotificationQueue queue,
            TelegramSubscriberRepository subscriberRepository,
            UserFilterRepository userFilterRepository,
            CarFilterMatcher carFilterMatcher,
            CarImageDownloadService carImageDownloadService,
            CarCardFormatter carCardFormatter,
            TelegramDeliveryService telegramDeliveryService,
            TelegramClient telegramClient,
            MessageService messages
    ) {
        this.queue = queue;
        this.subscriberRepository = subscriberRepository;
        this.userFilterRepository = userFilterRepository;
        this.carFilterMatcher = carFilterMatcher;
        this.carImageDownloadService = carImageDownloadService;
        this.carCardFormatter = carCardFormatter;
        this.telegramDeliveryService = telegramDeliveryService;
        this.telegramClient = telegramClient;
        this.messages = messages;
    }

    int drainQueue() {
        List<CarEntity> batch;
        while (!(batch = queue.unplanned()).isEmpty()) {
            queue.plan(batch, recipients(batch));
        }
        int sent = 0;
        int reached = 0;
        Map<String, LongSummaryStatistics> timing = new TreeMap<>();
        for (var entry : queue.due().entrySet()) {
            long chat = entry.getKey();
            var ids = entry.getValue();
            try {
                var subscriber = subscriberRepository.findByChatId(chat).orElse(null);
                if (subscriber == null || subscriber.isNotificationsPaused()) {
                    queue.finish(chat, ids);
                    continue;
                }
                var filters = userFilterRepository.accessibleFilters(chat);
                var cars = matching(subscriber, queue.active(ids), filters);
                var retained = cars.stream().map(CarEntity::getId).collect(java.util.stream.Collectors.toSet());
                queue.finish(chat, ids.stream().filter(id -> !retained.contains(id)).toList());
                if (cars.isEmpty()) continue;
                String lang = resolveLanguage(filters.get(0));
                boolean digest = "DIGEST".equalsIgnoreCase(subscriber.getNotificationMode());
                boolean delivered = false;
                for (int start = 0; start < cars.size();) {
                    int end = start + 1;
                    if (digest) {
                        while (end < cars.size() && buildDigestText(cars.subList(start, end + 1), lang)
                                .length() <= MAX_MESSAGE_LENGTH) end++;
                    }
                    var part = cars.subList(start, end);
                    boolean ok = digest ? sendDigest(chat, part, lang) : sendCar(chat, part.get(0), lang);
                    if (!ok) {
                        queue.retry(chat, part.stream().map(CarEntity::getId).toList());
                        break;
                    }
                    queue.finish(chat, part.stream().map(CarEntity::getId).toList());
                    addSentNotifications(subscriber, part.size());
                    var time = LocalDateTime.now();
                    part.forEach(car -> recordDeliveryTiming(timing, car, time));
                    sent += part.size();
                    delivered = true;
                    start = end;
                }
                if (delivered) reached++;
            } catch (BotBlockedException blocked) {
                queue.finish(chat, ids);
            } catch (RuntimeException failure) {
                log.error("Notification batch failed; retaining unfinished jobs", failure);
                queue.retry(chat, ids);
            }
        }
        log.info("NOTIFICATION_REACH subscribers_reached={} listing_deliveries={}", reached, sent);
        timing.forEach((source, stats) -> log.info(
                "NOTIFICATION_TIMING source={} samples={} saved_to_sent_min_ms={} saved_to_sent_avg_ms={} saved_to_sent_max_ms={}",
                source, stats.getCount(), stats.getMin(), Math.round(stats.getAverage()), stats.getMax()));
        return sent;
    }

    Map<Long, List<CarEntity>> recipients(List<CarEntity> cars) {
        Map<Long, List<CarEntity>> result = new LinkedHashMap<>();
        var unique = deduplicateCars(cars);
        for (var subscriber : subscriberRepository.findAll()) {
            Long chat = subscriber.getChatId();
            if (chat == null || chat == 0 || subscriber.isNotificationsPaused()) continue;
            var matches = matching(subscriber, unique, userFilterRepository.accessibleFilters(chat));
            if (!matches.isEmpty()) result.put(chat, matches);
        }
        return result;
    }

    private List<CarEntity> matching(TelegramSubscriberEntity subscriber, List<CarEntity> cars,
                                     List<UserFilterEntity> accessible) {
        var filters = accessible.stream().filter(UserFilterEntity::isFilterReady)
                .filter(this::hasActiveNotificationFilter).toList();
        if (filters.isEmpty()) return List.of();
        resetDailyCounterIfNeeded(subscriber);
        return cars.stream().filter(car -> filters.stream().anyMatch(filter ->
                        logFilterDecision(subscriber.getChatId(), car, filter)))
                .limit(Math.max(0, remainingNotificationsToday(subscriber))).toList();
    }

    private void recordDeliveryTiming(Map<String, LongSummaryStatistics> timing, CarEntity car, LocalDateTime sentAt) {
        LocalDateTime savedAt = car.getCreatedAt();
        if (savedAt == null || savedAt.isAfter(sentAt)) {
            return;
        }
        String source = car.getSource() == null ? "UNKNOWN" : car.getSource();
        timing.computeIfAbsent(source, ignored -> new LongSummaryStatistics())
                .accept(Duration.between(savedAt, sentAt).toMillis());
    }

    private boolean hasActiveNotificationFilter(UserFilterEntity filter) {
        if (filter == null) {
            return false;
        }

        return hasText(filter.getCarType())
                || hasText(filter.getBrand())
                || hasText(filter.getModelQuery())
                || filter.getMaxPrice() != null
                || filter.getMaxMileage() != null
                || hasText(filter.getLocation())
                || hasText(filter.getFuelType())
                || hasText(filter.getTransmission())
                || filter.getYearFrom() != null;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private void resetDailyCounterIfNeeded(TelegramSubscriberEntity subscriber) {
        LocalDate today = LocalDate.now();

        if (!today.equals(subscriber.getNotificationCountDate())) {
            subscriber.setNotificationCountDate(today);
            subscriber.setNotificationsSentToday(0);
            subscriberRepository.save(subscriber);
        }
    }

    private int remainingNotificationsToday(TelegramSubscriberEntity subscriber) {
        Integer limit = subscriber.getDailyNotificationLimit();

        if (limit == null || limit <= 0) {
            return Integer.MAX_VALUE;
        }

        int sentToday = subscriber.getNotificationsSentToday() == null
                ? 0
                : subscriber.getNotificationsSentToday();

        return Math.max(0, limit - sentToday);
    }

    private void addSentNotifications(TelegramSubscriberEntity subscriber, int amount) {
        if (amount <= 0) {
            return;
        }

        resetDailyCounterIfNeeded(subscriber);

        int sentToday = subscriber.getNotificationsSentToday() == null
                ? 0
                : subscriber.getNotificationsSentToday();

        subscriber.setNotificationsSentToday(sentToday + amount);
        subscriber.setUpdatedAt(LocalDateTime.now());
        subscriberRepository.save(subscriber);
    }

    private List<CarEntity> deduplicateCars(List<CarEntity> cars) {
        if (cars == null || cars.isEmpty()) {
            return List.of();
        }

        Map<String, CarEntity> uniqueByKey = new LinkedHashMap<>();

        for (CarEntity car : cars) {
            if (car == null) {
                continue;
            }

            String url = normalizeUrl(car.getUrl());

            if (url != null) {
                uniqueByKey.putIfAbsent(url, car);
                continue;
            }

            String fallbackKey = buildFallbackDedupKey(car);
            uniqueByKey.putIfAbsent(fallbackKey, car);
        }

        return new ArrayList<>(uniqueByKey.values());
    }

    private String buildFallbackDedupKey(CarEntity car) {
        return (safe(car.getSource()) + "|" +
                safe(car.getTitle()) + "|" +
                safe(car.getPrice()) + "|" +
                safe(car.getLocation())).toLowerCase(Locale.ROOT);
    }

    private boolean logFilterDecision(Long chatId, CarEntity car, UserFilterEntity filter) {
        if (filter == null) {
            log.debug("FILTER chatId={} title='{}' result=PASS reason=no_filter",
                    chatId, safe(car.getTitle()));
            return true;
        }

        FilterCheckResult check = carFilterMatcher.check(car, filter);

        log.debug(
                "FILTER chatId={} title='{}' result={} | " +
                        "filter[carType={}, brand={}, modelQuery={}, maxPrice={}, location={}, maxMileage={}, fuelType={}, transmission={}, yearFrom={}] | " +
                        "car[carType={}, brand={}, priceValue={}, location={}, mileage={}, fuelType={}, transmission={}, year={}] | " +
                        "checks[carTypeOk={}, brandOk={}, modelOk={}, maxPriceOk={}, locationOk={}, mileageOk={}, fuelTypeOk={}, transmissionOk={}, yearOk={}]",
                chatId,
                safe(car.getTitle()),
                check.result() ? "PASS" : "FAIL",

                safe(filter.getCarType()),
                safe(filter.getBrand()),
                safe(filter.getModelQuery()),
                filter.getMaxPrice(),
                safe(filter.getLocation()),
                filter.getMaxMileage(),
                safe(filter.getFuelType()),
                safe(filter.getTransmission()),
                filter.getYearFrom(),

                safe(car.getCarType()),
                safe(car.getBrand()),
                car.getPriceValue(),
                safe(car.getLocation()),
                car.getMileage(),
                safe(car.getFuelType()),
                safe(car.getTransmission()),
                car.getYear(),

                check.carTypeOk(),
                check.brandOk(),
                check.modelOk(),
                check.maxPriceOk(),
                check.locationOk(),
                check.mileageOk(),
                check.fuelTypeOk(),
                check.transmissionOk(),
                check.yearOk()
        );

        return check.result();
    }

    private boolean sendCar(Long chatId, CarEntity car, String lang) {
        try {
            InlineKeyboardMarkup keyboard = buildOpenUrlKeyboard(car.getUrl(), lang);

            String formatted = formatCarCard(car, lang);
            String caption = limitLength(formatted, MAX_CAPTION_LENGTH);
            String textMessage = limitLength(formatted, MAX_MESSAGE_LENGTH);

            log.debug("Sending notification. chatId={} source={} title='{}'",
                    chatId, safe(car.getSource()), safe(car.getTitle()));

            if (hasUsableImage(car.getImageUrl())) {
                if (!carImageDownloadService.requiresDownload(car) && sendPhotoByUrl(chatId, car, caption, keyboard)) {
                    return true;
                }

                if (sendPhotoByDownload(chatId, car, caption, keyboard)) {
                    return true;
                }
            } else {
                log.debug("No usable image for car. source={} title='{}' url={} imageUrl={}",
                        safe(car.getSource()), safe(car.getTitle()), safe(car.getUrl()), safe(car.getImageUrl()));
            }

            if (sendPlaceholderPhoto(chatId, car, caption, keyboard)) {
                return true;
            }

            telegramDeliveryService.sendTextOrThrow(chatId, textMessage, keyboard);

            log.info("Notification sent as text fallback after photo delivery failed. source={} chatId={} title='{}'",
                    safe(car.getSource()), chatId, safe(car.getTitle()));

            return true;

        } catch (BotBlockedException e) {
            return false;
        } catch (Exception e) {
            removeBlockedSubscriber(chatId, e);

            log.error("Failed to send car notification. chatId={}, url={}",
                    chatId, safe(car.getUrl()), e);

            return false;
        }
    }

    private boolean sendDigest(Long chatId, List<CarEntity> cars, String lang) {
        if (cars == null || cars.isEmpty()) {
            return false;
        }

        try {
            telegramDeliveryService.sendTextOrThrow(
                    chatId,
                    buildDigestText(cars, lang),
                    null
            );

            log.debug("Sent digest notification. chatId={} cars={}", chatId, cars.size());
            return true;

        } catch (BotBlockedException e) {
            return false;
        } catch (Exception e) {
            removeBlockedSubscriber(chatId, e);

            log.error("Failed to send digest notification. chatId={}", chatId, e);
            return false;
        }
    }

    private String buildDigestText(List<CarEntity> cars, String lang) {
        String title = switch (lang) {
            case "ru" -> "🔔 Новые объявления по вашему фильтру";
            case "uk" -> "🔔 Нові оголошення за вашим фільтром";
            case "cs" -> "🔔 Nové inzeráty podle vašeho filtru";
            default -> "🔔 New listings matching your filter";
        };

        StringBuilder sb = new StringBuilder();
        sb.append(title).append(": ").append(cars.size()).append("\n\n");

        int index = 1;
        for (CarEntity car : cars) {
            sb.append(index++).append(". ").append(formatDigestCar(car)).append("\n");

            String url = normalizeUrl(car.getUrl());
            if (url != null) {
                sb.append(url).append("\n");
            }

            sb.append("\n");
        }

        return sb.toString().trim();
    }

    private String formatDigestCar(CarEntity car) {
        StringBuilder sb = new StringBuilder();
        sb.append(formatTitleForDigest(car.getTitle()));

        String price = formatPrice(car);
        if (price != null) {
            sb.append(" | ").append(price);
        }

        if (car.getYear() != null) {
            sb.append(" | ").append(car.getYear());
        }

        if (car.getMileage() != null) {
            sb.append(" | ").append(safeMileage(car.getMileage()));
        }

        String location = safeOrNull(car.getLocation());
        if (location != null) {
            sb.append(" | ").append(location);
        }

        return sb.toString();
    }

    private String formatTitleForDigest(String rawTitle) {
        if (rawTitle == null || rawTitle.isBlank()) {
            return "-";
        }

        String cleaned = removeLeadingDuplicatedBrand(rawTitle.replaceAll("\\s+", " ").trim());
        return cleaned.length() <= 70 ? cleaned : cleaned.substring(0, 67).trim() + "...";
    }

    private boolean sendPhotoByUrl(Long chatId,
                                   CarEntity car,
                                   String caption,
                                   InlineKeyboardMarkup keyboard) {
        try {
            String imageUrl = normalizeImageUrl(car.getImageUrl());
            if (imageUrl == null) {
                return false;
            }

            SendPhoto photo = SendPhoto.builder()
                    .chatId(chatId.toString())
                    .photo(new InputFile(imageUrl))
                    .caption(caption)
                    .replyMarkup(keyboard)
                    .build();

            telegramClient.execute(photo);

            log.debug("Photo sent by URL. source={} chatId={} title='{}'",
                    safe(car.getSource()), chatId, safe(car.getTitle()));

            return true;

        } catch (Exception e) {
            removeBlockedSubscriber(chatId, e);

            log.warn("Telegram could not fetch image by URL. source={} imageUrl={} carUrl={} reason={}",
                    safe(car.getSource()), safe(car.getImageUrl()), safe(car.getUrl()), e.getMessage());

            return false;
        }
    }

    private boolean sendPhotoByDownload(Long chatId,
                                        CarEntity car,
                                        String caption,
                                        InlineKeyboardMarkup keyboard) {
        File tempFile = null;

        try {
            tempFile = carImageDownloadService.downloadToTempFile(car);

            if (tempFile == null || !tempFile.exists() || tempFile.length() == 0) {
                log.warn("Downloaded image file is empty or missing. source={} title='{}' imageUrl={}",
                        safe(car.getSource()), safe(car.getTitle()), safe(car.getImageUrl()));
                return false;
            }

            SendPhoto photo = SendPhoto.builder()
                    .chatId(chatId.toString())
                    .photo(new InputFile(tempFile))
                    .caption(caption)
                    .replyMarkup(keyboard)
                    .build();

            telegramClient.execute(photo);

            log.debug("Photo sent by download. source={} chatId={} title='{}'",
                    safe(car.getSource()), chatId, safe(car.getTitle()));

            return true;

        } catch (Exception e) {
            removeBlockedSubscriber(chatId, e);

            log.warn("Failed to send downloaded image. source={} imageUrl={} carUrl={} reason={}",
                    safe(car.getSource()), safe(car.getImageUrl()), safe(car.getUrl()), e.getMessage());

            return false;

        } finally {
            if (tempFile != null && tempFile.exists()) {
                try {
                    Files.deleteIfExists(tempFile.toPath());
                } catch (Exception ignored) {
                }
            }
        }
    }

    private boolean sendPlaceholderPhoto(Long chatId,
                                         CarEntity car,
                                         String caption,
                                         InlineKeyboardMarkup keyboard) {
        File tempFile = null;

        try {
            ClassPathResource resource = new ClassPathResource(PLACEHOLDER_IMAGE_PATH);

            if (!resource.exists()) {
                log.warn("Placeholder image not found: {}", PLACEHOLDER_IMAGE_PATH);
                return false;
            }

            tempFile = File.createTempFile("car-placeholder-", ".jpg");

            try (InputStream in = resource.getInputStream();
                 FileOutputStream out = new FileOutputStream(tempFile)) {
                in.transferTo(out);
            }

            SendPhoto photo = SendPhoto.builder()
                    .chatId(chatId.toString())
                    .photo(new InputFile(tempFile))
                    .caption(caption)
                    .replyMarkup(keyboard)
                    .build();

            telegramClient.execute(photo);

            log.debug("Placeholder photo sent. source={} chatId={} title='{}'",
                    safe(car.getSource()), chatId, safe(car.getTitle()));

            return true;

        } catch (Exception e) {
            removeBlockedSubscriber(chatId, e);

            log.warn("Failed to send placeholder photo. source={} title='{}' reason={}",
                    safe(car.getSource()), safe(car.getTitle()), e.getMessage());

            return false;

        } finally {
            if (tempFile != null && tempFile.exists()) {
                try {
                    Files.deleteIfExists(tempFile.toPath());
                } catch (Exception ignored) {
                }
            }
        }
    }

    private InlineKeyboardMarkup buildOpenUrlKeyboard(String url, String lang) {

        String normalizedUrl = normalizeUrl(url);
        if (normalizedUrl == null) {
            return null;
        }

        InlineKeyboardButton openButton = InlineKeyboardButton.builder()
                .text(messages.get(lang, "car.open"))
                .url(normalizedUrl)
                .build();

        InlineKeyboardRow row = new InlineKeyboardRow(openButton);

        return InlineKeyboardMarkup.builder()
                .keyboardRow(row)
                .build();
    }

    private boolean hasUsableImage(String imageUrl) {
        String normalized = normalizeImageUrl(imageUrl);
        if (normalized == null) {
            return false;
        }

        String lower = normalized.toLowerCase(Locale.ROOT);

        return !lower.contains("empty.gif")
                && !lower.contains("placeholder")
                && !lower.contains("no-image")
                && !lower.contains("no_image")
                && !lower.contains("default");
    }

    private String formatCarCard(CarEntity car, String lang) {
        String title = formatTitle(car.getTitle());
        String price = formatPrice(car);
        String location = safeOrNull(car.getLocation());
        String year = safeYear(car.getYear());
        String mileage = safeMileage(car.getMileage());
        String fuel = safeFuelType(car.getFuelType(), lang);
        String transmission = safeTransmission(car.getTransmission(), lang);
        String source = formatSource(car.getSource());
        String freshness = formatFreshness(lang, car.getCreatedAt());

        StringBuilder sb = new StringBuilder();

        sb.append("🚗 ").append(title).append("\n\n");

        if (price != null) {
            sb.append("💰 ").append(price).append("\n");
        }

        if (location != null) {
            sb.append("📍 ").append(messages.get(lang, "label.location")).append(": ").append(location).append("\n");
        }

        if (year != null) {
            sb.append("📅 ").append(messages.get(lang, "label.year")).append(": ").append(year).append("\n");
        }

        if (mileage != null) {
            sb.append("🛣 ").append(messages.get(lang, "label.mileage")).append(": ").append(mileage).append("\n");
        }

        if (fuel != null) {
            sb.append("⛽ ").append(messages.get(lang, "label.fuelType")).append(": ").append(fuel).append("\n");
        }

        if (transmission != null) {
            sb.append("⚙️ ").append(messages.get(lang, "label.transmission")).append(": ").append(transmission).append("\n");
        }

        if (source != null) {
            sb.append("🌐 ").append(messages.get(lang, "label.source")).append(": ").append(source).append("\n");
        }

        if ("USER".equalsIgnoreCase(car.getSource()) && car.getSellerContact() != null && !car.getSellerContact().isBlank()) {
            sb.append("☎️ ").append(car.getSellerContact().trim()).append("\n");
        }

        appendUserListingDescription(sb, car, lang);

        if (freshness != null) {
            sb.append("🕒 ").append(freshness).append("\n");
        }

        return sb.toString().trim();
    }

    private void appendUserListingDescription(StringBuilder sb, CarEntity car, String lang) {
        if (!"USER".equalsIgnoreCase(car.getSource())) {
            return;
        }

        String description = safeListingDescription(car.getDescription());
        if (description == null) {
            return;
        }

        sb.append("📝 ").append(listingDescriptionLabel(lang)).append(": ").append(description).append("\n");
    }

    private String listingDescriptionLabel(String lang) {
        return switch (lang) {
            case "ru" -> "Описание";
            case "uk" -> "Опис";
            case "cs" -> "Popis";
            default -> "Info";
        };
    }

    private String safeListingDescription(String description) {
        String value = safeOrNull(description);
        if (value == null) {
            return null;
        }
        return limitText(value.replaceAll("\\s+", " ").trim(), 350);
    }

    private String limitText(String value, int maxLen) {
        if (value == null) {
            return "";
        }
        String normalized = value.replaceAll("\\s+", " ").trim();
        return normalized.length() <= maxLen ? normalized : normalized.substring(0, maxLen).trim();
    }

    private String formatTitle(String rawTitle) {
        return carCardFormatter.formatTitle(rawTitle);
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

    private String formatFreshness(String lang, LocalDateTime createdAt) {
        return carCardFormatter.formatFreshness(lang, createdAt);
    }

    private String safeYear(Integer year) {
        return year == null ? null : String.valueOf(year);
    }

    private String safeMileage(Integer mileage) {
        if (mileage == null || mileage <= 0) {
            return null;
        }

        return String.format(Locale.US, "%,d km", mileage).replace(",", " ");
    }

    private String safeFuelType(String fuelType, String lang) {
        if (fuelType == null || fuelType.isBlank()) {
            return null;
        }

        return messages.getOrDefault(lang, "fuelType." + fuelType, fuelType);
    }

    private String safeTransmission(String transmission, String lang) {
        if (transmission == null || transmission.isBlank()) {
            return null;
        }

        return messages.getOrDefault(lang, "transmission." + transmission, transmission);
    }

    private String resolveLanguage(UserFilterEntity filter) {

        if (filter == null || filter.getLanguageCode() == null || filter.getLanguageCode().isBlank()) {
            return "cs";
        }

        String lang = filter.getLanguageCode().toLowerCase(Locale.ROOT);

        if (lang.startsWith("ru")) {
            return "ru";
        }

        if (lang.startsWith("uk")) {
            return "uk";
        }

        if (lang.startsWith("en")) {
            return "en";
        }

        return "cs";
    }

    private String limitLength(String text, int maxLength) {
        if (text == null) {
            return "";
        }

        String normalized = text.replaceAll("\\n{3,}", "\n\n").trim();

        if (normalized.length() <= maxLength) {
            return normalized;
        }

        return normalized.substring(0, maxLength - 3).trim() + "...";
    }

    private String normalizeUrl(String url) {
        if (url == null) {
            return null;
        }

        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return null;
        }

        if (!(trimmed.startsWith("http://") || trimmed.startsWith("https://"))) {
            return null;
        }

        return trimmed;
    }

    private String normalizeImageUrl(String imageUrl) {
        String normalized = normalizeUrl(imageUrl);
        if (normalized == null) {
            return null;
        }

        String lower = normalized.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".svg")) {
            return null;
        }

        return normalized;
    }

    private void removeBlockedSubscriber(Long chatId, Exception e) {
        String message = e.getMessage();

        if (message != null &&
                (message.contains("[403]") ||
                        message.toLowerCase(Locale.ROOT).contains("bot was blocked by the user"))) {

            subscriberRepository.deleteByChatId(chatId);

            log.warn("Subscriber removed because bot was blocked. chatId={}", chatId);

            throw new BotBlockedException();
        }
    }

    private static class BotBlockedException extends RuntimeException {
    }

    private String safe(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private String safeOrNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
