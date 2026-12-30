package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

import java.io.File;
import java.nio.file.Files;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TelegramDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(TelegramDeliveryService.class);

    private final TelegramClient telegramClient;
    private final CarImageDownloadService carImageDownloadService;
    private final ConcurrentHashMap<Long, Pause> pauses = new ConcurrentHashMap<>();

    private record Pause(Instant until, boolean unreachable) {}

    static final class DeliveryStopped extends RuntimeException {
        final boolean unreachable;
        final Instant retryAt;

        DeliveryStopped(boolean unreachable, Instant retryAt) {
            this.unreachable = unreachable;
            this.retryAt = retryAt;
        }
    }

    public void onIncomingMessage(Long chatId) {
        if (chatId != null) pauses.computeIfPresent(chatId, (key, pause) -> pause.unreachable() ? null : pause);
    }

    private void checkPause(Long chatId) {
        Pause pause = pauses.get(chatId);
        if (pause == null) return;
        if (Instant.now().isBefore(pause.until())) throw new DeliveryStopped(pause.unreachable(), pause.until());
        pauses.remove(chatId, pause);
    }

    static String reason(TelegramApiRequestException error) {
        String description = String.valueOf(error.getApiResponse()).toLowerCase(Locale.ROOT);
        return switch (error.getErrorCode() == null ? 0 : error.getErrorCode()) {
            case 400 -> {
                if (description.contains("chat not found")) yield "chat_not_found";
                if (description.contains("too long")) yield "too_long";
                if (description.contains("parse entities")) yield "formatting";
                if (description.contains("button") || description.contains("keyboard")) yield "keyboard";
                yield "bad_request";
            }
            case 403 -> {
                if (description.contains("blocked by the user")) yield "blocked";
                if (description.contains("user is deactivated")) yield "deactivated";
                yield "forbidden";
            }
            case 401 -> "unauthorized";
            case 429 -> "rate_limited";
            default -> "api_error";
        };
    }

    @FunctionalInterface
    private interface Request { void execute() throws Exception; }

    private void deliver(Long chatId, String method, Request request) throws Exception {
        checkPause(chatId);
        try {
            request.execute();
        } catch (TelegramApiRequestException error) {
            String reason = reason(error);
            Integer retry = error.getParameters() == null ? null : error.getParameters().getRetryAfter();
            log.warn("Telegram delivery failed method={} code={} reason={} retry_after_seconds={}",
                    method, error.getErrorCode(), reason, retry);
            boolean unreachable = reason.equals("blocked") || reason.equals("deactivated") || reason.equals("chat_not_found");
            if (unreachable || reason.equals("rate_limited")) {
                int seconds = unreachable ? 86400 : retry == null ? 1 : Math.max(1, retry);
                Instant until = Instant.now().plusSeconds(seconds);
                pauses.put(chatId, new Pause(until, unreachable));
                throw new DeliveryStopped(unreachable, until);
            }
            if (reason.equals("forbidden") || reason.equals("unauthorized") || reason.equals("keyboard")) {
                throw new DeliveryStopped(false, null);
            }
            throw error;
        }
    }

    public TelegramDeliveryService(TelegramClient telegramClient, CarImageDownloadService carImageDownloadService) {
        this.telegramClient = telegramClient;
        this.carImageDownloadService = carImageDownloadService;
    }

    public boolean sendText(Long chatId, String text, ReplyKeyboard keyboard) {
        try {
            sendTextOrThrow(chatId, text, keyboard);
            return true;
        } catch (DeliveryStopped | TelegramApiRequestException e) {
            return false;
        } catch (Exception e) {
            log.warn("Telegram text delivery failed type={}", e.getClass().getSimpleName());
            return false;
        }
    }

    public void sendTextOrThrow(Long chatId, String text, ReplyKeyboard keyboard) throws Exception {
        deliver(chatId, "text", () -> telegramClient.execute(SendMessage.builder()
                .chatId(chatId.toString())
                .text(text)
                .replyMarkup(keyboard)
                .build()));
    }

    void sendPhotoOrThrow(Long chatId, SendPhoto photo) throws Exception {
        deliver(chatId, "photo", () -> telegramClient.execute(photo));
    }

    public boolean sendCarCard(Long chatId, CarEntity car, String caption, InlineKeyboardMarkup keyboard) {
        try {
            if (car != null && hasImage(car.getImageUrl())) {
                if (sendPhotoByUrl(chatId, car.getImageUrl(), caption, keyboard)) return true;
                if (sendPhotoByDownload(chatId, car, caption, keyboard)) return true;
            }
        } catch (DeliveryStopped stopped) {
            return false;
        }

        return sendText(chatId, caption, keyboard);
    }

    private boolean sendPhotoByUrl(Long chatId, String imageUrl, String caption, InlineKeyboardMarkup keyboard) {
        try {
            sendPhotoOrThrow(chatId, SendPhoto.builder()
                    .chatId(chatId.toString())
                    .photo(new InputFile(imageUrl))
                    .caption(caption)
                    .replyMarkup(keyboard)
                    .build());
            return true;
        } catch (DeliveryStopped stopped) {
            throw stopped;
        } catch (Exception e) {
            log.debug("Telegram photo delivery failed type={}", e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean sendPhotoByDownload(Long chatId, CarEntity car, String caption, InlineKeyboardMarkup keyboard) {
        File tempFile = null;
        try {
            tempFile = carImageDownloadService.downloadToTempFile(car);
            if (tempFile == null || !tempFile.exists() || tempFile.length() == 0) return false;
            sendPhotoOrThrow(chatId, SendPhoto.builder()
                    .chatId(chatId.toString())
                    .photo(new InputFile(tempFile))
                    .caption(caption)
                    .replyMarkup(keyboard)
                    .build());
            return true;
        } catch (DeliveryStopped stopped) {
            throw stopped;
        } catch (Exception e) {
            log.debug("Telegram photo delivery failed type={}", e.getClass().getSimpleName());
            return false;
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile.toPath());
                } catch (Exception ignored) {
                }
            }
        }
    }

    private boolean hasImage(String imageUrl) {
        return imageUrl != null && !imageUrl.isBlank() && !imageUrl.toLowerCase().contains("empty.gif");
    }
}
