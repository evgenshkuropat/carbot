package com.yourapp.carbot.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.telegram.telegrambots.meta.api.methods.send.SendPhoto;
import org.telegram.telegrambots.meta.api.objects.ResponseParameters;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;
import com.yourapp.carbot.entity.CarEntity;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TelegramDeliveryServiceTest {

    private TelegramApiRequestException error(int code, String description) {
        var exception = mock(TelegramApiRequestException.class);
        when(exception.getErrorCode()).thenReturn(code);
        when(exception.getApiResponse()).thenReturn(description);
        return exception;
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void pausesOnlyBlockedChatUntilNewMessageAndKeepsLogsPrivate(CapturedOutput output) throws Exception {
        var client = mock(TelegramClient.class);
        var delivery = new TelegramDeliveryService(client, null);
        doThrow(error(403, "Forbidden: bot was blocked by the user private-data")).doReturn(null)
                .when(client).execute(any(SendMessage.class));
        assertThat(delivery.sendText(987654321L, "private-data", null)).isFalse();
        assertThat(delivery.sendText(987654321L, "private-data", null)).isFalse();
        assertThat(delivery.sendText(10L, "other", null)).isTrue();
        delivery.onIncomingMessage(987654321L);
        assertThat(delivery.sendText(987654321L, "hello", null)).isTrue();
        verify(client, times(3)).execute(any(SendMessage.class));
        assertThat(output.getAll()).contains("code=403 reason=blocked").doesNotContain("private-data", "987654321");
    }

    @Test
    void doesNotPauseForbiddenChatOrBadMessage() throws Exception {
        var client = mock(TelegramClient.class);
        var delivery = new TelegramDeliveryService(client, null);
        var denied = error(403, "Forbidden: permission denied");
        var tooLong = error(400, "Bad Request: message is too long");
        doThrow(denied).doThrow(tooLong).doReturn(null).when(client).execute(any(SendMessage.class));
        assertThat(delivery.sendText(1L, "x", null)).isFalse();
        assertThat(delivery.sendText(1L, "y", null)).isFalse();
        assertThat(delivery.sendText(1L, "z", null)).isTrue();
    }

    @Test
    void rateLimitStopsImageFallbackAndSurvivesIncomingMessage() throws Exception {
        var client = mock(TelegramClient.class);
        var download = mock(CarImageDownloadService.class);
        var delivery = new TelegramDeliveryService(client, download);
        var limited = error(429, "Too Many Requests");
        when(limited.getParameters()).thenReturn(new ResponseParameters(null, 30));
        doThrow(limited).when(client).execute(any(SendPhoto.class));
        var car = new CarEntity();
        car.setImageUrl("https://example.org/car.jpg");
        assertThat(delivery.sendCarCard(42L, car, "caption", null)).isFalse();
        delivery.onIncomingMessage(42L);
        assertThat(delivery.sendText(42L, "next", null)).isFalse();
        verifyNoInteractions(download);
        verify(client, never()).execute(any(SendMessage.class));
    }

    @Test
    void reportsFailedTextDeliveryWithoutThrowing() throws Exception {
        TelegramClient telegramClient = mock(TelegramClient.class);
        doThrow(new RuntimeException("Telegram unavailable"))
                .when(telegramClient).execute(any(SendMessage.class));
        TelegramDeliveryService service = new TelegramDeliveryService(telegramClient, mock(CarImageDownloadService.class));

        boolean delivered = service.sendText(42L, "Test", null);

        assertThat(delivered).isFalse();
    }
}
