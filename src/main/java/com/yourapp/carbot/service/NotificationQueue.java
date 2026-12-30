package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import com.yourapp.carbot.repository.CarRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;

@Service
public class NotificationQueue {
    private final CarRepository cars;
    private final JdbcTemplate db;

    public NotificationQueue(CarRepository cars, JdbcTemplate db) {
        this.cars = cars;
        this.db = db;
    }

    @Transactional
    public CarEntity insert(CarEntity car) {
        var saved = cars.saveAndFlush(car);
        db.update("INSERT INTO car_notifications(car_id) VALUES (?)", saved.getId());
        return saved;
    }

    List<CarEntity> unplanned() {
        return cars.findAllById(db.queryForList(
                "SELECT car_id FROM car_notifications WHERE chat_id=0 ORDER BY car_id LIMIT 500", Long.class));
    }

    // Only the scheduler holding the cross-instance lock can plan or drain jobs.
    @Transactional
    public void plan(List<CarEntity> batch, Map<Long, List<CarEntity>> matches) {
        if (batch.isEmpty()) return;
        List<Object[]> jobs = new ArrayList<>();
        matches.forEach((chat, list) -> list.forEach(car -> jobs.add(new Object[]{car.getId(), chat})));
        if (!jobs.isEmpty()) db.batchUpdate("INSERT INTO car_notifications(car_id,chat_id) VALUES (?,?)", jobs);
        db.batchUpdate("DELETE FROM car_notifications WHERE car_id=? AND chat_id=0",
                batch.stream().map(car -> new Object[]{car.getId()}).toList());
    }

    Map<Long, List<Long>> due() {
        Map<Long, List<Long>> result = new LinkedHashMap<>();
        db.query("""
                SELECT chat_id,car_id FROM car_notifications
                WHERE chat_id<>0 AND due_at<=CURRENT_TIMESTAMP ORDER BY due_at,car_id
                """, r -> { result.computeIfAbsent(r.getLong(1), k -> new ArrayList<>()).add(r.getLong(2)); });
        return result;
    }

    List<CarEntity> active(List<Long> ids) {
        return cars.findAllById(ids).stream().filter(c -> "ACTIVE".equals(c.getListingStatus()))
                .sorted(Comparator.comparing(CarEntity::getId)).toList();
    }

    void finish(long chat, List<Long> ids) {
        if (!ids.isEmpty()) db.batchUpdate("DELETE FROM car_notifications WHERE chat_id=? AND car_id=?",
                ids.stream().map(id -> new Object[]{chat, id}).toList());
    }

    @Transactional
    public void defer(long chat, List<Long> ids, java.time.Instant until) {
        var due = until.atOffset(java.time.ZoneOffset.UTC);
        db.batchUpdate("UPDATE car_notifications SET due_at=? WHERE chat_id=? AND car_id=? AND due_at<?",
                ids.stream().map(id -> new Object[]{due, chat, id, due}).toList());
    }

    @Transactional
    public void retry(long chat, List<Long> ids) {
        var due = OffsetDateTime.now().plusMinutes(5);
        db.batchUpdate("UPDATE car_notifications SET attempts=attempts+1,due_at=? WHERE chat_id=? AND car_id=?",
                ids.stream().map(id -> new Object[]{due, chat, id}).toList());
        int expired = db.update("DELETE FROM car_notifications WHERE chat_id=? AND attempts>=5", chat);
        if (expired > 0) org.slf4j.LoggerFactory.getLogger(NotificationQueue.class)
                .warn("Notification retry limit reached for {} deliveries", expired);
    }
}
