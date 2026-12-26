package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.UserFilterEntity;
import com.yourapp.carbot.repository.UserFilterRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

import java.time.LocalDateTime;
import java.util.Optional;

@Service
public class UserFilterService {

    private final UserFilterRepository repository;

    public UserFilterService(UserFilterRepository repository) {
        this.repository = repository;
    }

    public UserFilterEntity getOrCreate(Long chatId) {
        return selected(primary(chatId));
    }

    public UserFilterEntity primary(Long chatId) {
        return repository.findByChatId(chatId).orElseGet(() -> {
            UserFilterEntity entity = new UserFilterEntity();
            entity.setChatId(chatId);
            entity.setCreatedAt(LocalDateTime.now());
            entity.setUpdatedAt(LocalDateTime.now());
            return repository.save(entity);
        });
    }

    public void save(UserFilterEntity filter) {
        if (filter.getCreatedAt() == null) {
            filter.setCreatedAt(LocalDateTime.now());
        }

        filter.setUpdatedAt(LocalDateTime.now());
        repository.save(filter);
    }

    public Optional<UserFilterEntity> findByChatId(Long chatId) {
        return repository.findByChatId(chatId).map(this::selected);
    }

    private UserFilterEntity selected(UserFilterEntity main) {
        if (main.getSelectedSlot() == 1 || !premium(main.getChatId())) return main;
        var current = repository.findByChatIdAndFilterSlot(main.getChatId(), main.getSelectedSlot()).orElse(main);
        current.setLanguageCode(main.getLanguageCode());
        return current;
    }

    public boolean premium(Long chatId) {
        return repository.premiumActive(chatId);
    }

    public boolean restorePrimaryIfExpired(Long chatId) {
        UserFilterEntity main = repository.findByChatId(chatId).orElse(null);
        if (main == null || main.getSelectedSlot() == 1 || premium(chatId)) return false;
        main.setSelectedSlot(1);
        save(main);
        return true;
    }

    public List<UserFilterEntity> accessible(Long chatId) {
        return repository.accessibleFilters(chatId);
    }

    @Transactional
    public boolean select(Long chatId, int slot) {
        if (slot < 1 || slot > 5 || (slot > 1 && !premium(chatId))) return false;
        UserFilterEntity main = primary(chatId);
        if (slot > 1 && repository.findByChatIdAndFilterSlot(chatId, slot).isEmpty()) {
            UserFilterEntity extra = new UserFilterEntity();
            extra.setChatId(chatId);
            extra.setFilterSlot(slot);
            extra.setFilterReady(false);
            extra.setLanguageCode(main.getLanguageCode());
            save(extra);
        }
        main.setSelectedSlot(slot);
        save(main);
        return true;
    }

    public boolean isConfigured(UserFilterEntity filter) {
        return filter != null && (
                hasText(filter.getCarType()) || hasText(filter.getBrand()) || hasText(filter.getModelQuery())
                        || filter.getMaxPrice() != null || filter.getMaxMileage() != null || hasText(filter.getLocation())
                        || hasText(filter.getFuelType()) || hasText(filter.getTransmission()) || filter.getYearFrom() != null
        );
    }

    public void clearFilter(Long chatId) {
        Optional<UserFilterEntity> existing = findByChatId(chatId);
        if (existing.isEmpty()) {
            return;
        }

        UserFilterEntity filter = existing.get();
        filter.setFilterReady(filter.getFilterSlot() == 1);
        filter.setCarType(null);
        filter.setBrand(null);
        filter.setModelQuery(null);
        filter.setMaxPrice(null);
        filter.setMaxMileage(null);
        filter.setLocation(null);
        filter.setFuelType(null);
        filter.setTransmission(null);
        filter.setYearFrom(null);
        filter.setUpdatedAt(LocalDateTime.now());

        repository.save(filter);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
