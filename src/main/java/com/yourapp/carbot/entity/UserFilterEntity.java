package com.yourapp.carbot.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "user_filters", uniqueConstraints = @UniqueConstraint(columnNames = {"chat_id", "filter_slot"}))
public class UserFilterEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "language_code", length = 10)
    private String languageCode;

    @Column(name = "chat_id", nullable = false)
    private Long chatId;

    @Column(name = "filter_slot", nullable = false)
    private int filterSlot = 1;
    @Column(nullable = false)
    private int selectedSlot = 1;
    @Column(nullable = false)
    private boolean filterReady = true;

    public int getFilterSlot() { return filterSlot; }
    public void setFilterSlot(int slot) { filterSlot = slot; }
    public int getSelectedSlot() { return selectedSlot; }
    public void setSelectedSlot(int slot) { selectedSlot = slot; }
    public boolean isFilterReady() { return filterReady; }
    public void setFilterReady(boolean ready) { filterReady = ready; }

    @Column(length = 100)
    private String carType;

    @Column(length = 300)
    private String brand;

    @Column(name = "model_query", length = 255)
    private String modelQuery;

    private Integer maxPrice;
    private Integer maxMileage;

    @Column(length = 100)
    private String location;

    @Column(length = 50)
    private String fuelType;

    @Column(length = 30)
    private String transmission;

    private Integer yearFrom;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public UserFilterEntity() {
    }

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();

        if (createdAt == null) {
            createdAt = now;
        }

        updatedAt = now;
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public String getLanguageCode() {
        return languageCode;
    }

    public void setLanguageCode(String languageCode) {
        this.languageCode = languageCode;
    }

    public Long getChatId() {
        return chatId;
    }

    public void setChatId(Long chatId) {
        this.chatId = chatId;
    }

    public String getCarType() {
        return carType;
    }

    public void setCarType(String carType) {
        this.carType = carType;
    }

    public String getBrand() {
        // Legacy filters stored brands in selection order, separated by commas.
        return firstBrand(brand);
    }

    public void setBrand(String brand) {
        this.brand = firstBrand(brand);
    }

    private static String firstBrand(String value) {
        if (value == null || !value.contains(",")) return value;
        return java.util.Arrays.stream(value.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).findFirst().orElse(null);
    }

    public String getModelQuery() {
        return modelQuery;
    }

    public void setModelQuery(String modelQuery) {
        this.modelQuery = modelQuery;
    }

    public Integer getMaxPrice() {
        return maxPrice;
    }

    public void setMaxPrice(Integer maxPrice) {
        this.maxPrice = maxPrice;
    }

    public Integer getMaxMileage() {
        return maxMileage;
    }

    public void setMaxMileage(Integer maxMileage) {
        this.maxMileage = maxMileage;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public String getFuelType() {
        return fuelType;
    }

    public void setFuelType(String fuelType) {
        this.fuelType = fuelType;
    }

    public String getTransmission() {
        return transmission;
    }

    public void setTransmission(String transmission) {
        this.transmission = transmission;
    }

    public Integer getYearFrom() {
        return yearFrom;
    }

    public void setYearFrom(Integer yearFrom) {
        this.yearFrom = yearFrom;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
