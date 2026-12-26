package com.yourapp.carbot.repository;

import com.yourapp.carbot.entity.UserFilterEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;

import java.util.Optional;

public interface UserFilterRepository extends JpaRepository<UserFilterEntity, Long> {

    Optional<UserFilterEntity> findByChatIdAndFilterSlot(Long chatId, int slot);

    default Optional<UserFilterEntity> findByChatId(Long chatId) {
        return findByChatIdAndFilterSlot(chatId, 1);
    }

    @Query(value = "SELECT EXISTS(SELECT 1 FROM premium_access WHERE chat_id=?1 AND premium_until>CURRENT_TIMESTAMP)", nativeQuery = true)
    boolean premiumActive(Long chatId);

    @Query(value = """
            SELECT f.* FROM user_filters f WHERE f.chat_id=?1 AND (f.filter_slot=1 OR EXISTS (
                SELECT 1 FROM premium_access p WHERE p.chat_id=f.chat_id AND p.premium_until>CURRENT_TIMESTAMP
            )) ORDER BY f.filter_slot
            """, nativeQuery = true)
    List<UserFilterEntity> accessibleFilters(Long chatId);
}
