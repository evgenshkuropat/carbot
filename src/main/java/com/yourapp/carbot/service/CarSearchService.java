package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;
import com.yourapp.carbot.entity.UserFilterEntity;
import com.yourapp.carbot.repository.CarRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import org.springframework.data.domain.PageRequest;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class CarSearchService {

    private static final Logger log = LoggerFactory.getLogger(CarSearchService.class);
    private static final int TIPCARS_SEARCH_MAX_AGE_DAYS = 14;

    private final ListingChecks checks;
    private final CarRepository carRepository;
    private final UserFilterService userFilterService;
    private final CarFilterMatcher carFilterMatcher;

    public CarSearchService(CarRepository carRepository,
                            UserFilterService userFilterService,
                            CarFilterMatcher carFilterMatcher, ListingChecks checks) {
        this.checks = checks;
        this.carRepository = carRepository;
        this.userFilterService = userFilterService;
        this.carFilterMatcher = carFilterMatcher;
    }

    public List<CarEntity> findMatchingCars(Long chatId, int limit) {
        UserFilterEntity filter = userFilterService.findByChatId(chatId).orElse(null);

        if (filter == null) {
            log.debug("Search skipped: filter is null for chatId={}", chatId);
            return List.of();
        }

        if (limit <= 0) return List.of();
        var page = PageRequest.of(0, 500);
        CarEntity cursor = null;
        List<CarEntity> matched = new ArrayList<>();
        do {
            var batch = carRepository.searchBatch(filter.getMaxPrice(), filter.getMaxMileage(), filter.getYearFrom(),
                    cursor == null ? null : cursor.getCreatedAt(), cursor == null ? null : cursor.getId(), page);
            for (var car : batch) {
                if (isSearchableCar(car) && carFilterMatcher.matches(car, filter)) matched.add(car);
            }
            matched = deduplicateSearchResults(matched, limit);
            if (batch.size() < page.getPageSize()) break;
            cursor = batch.get(batch.size() - 1);
        } while (matched.size() < limit);
        try {
            checks.request(matched);
        } catch (RuntimeException e) {
            log.warn("Unable to enqueue listing checks", e);
        }
        return matched;
    }

    private List<CarEntity> deduplicateSearchResults(List<CarEntity> cars, int limit) {
        List<CarEntity> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (CarEntity car : cars) {
            List<String> keys = searchDuplicateKeys(car);
            if (keys.stream().anyMatch(seen::contains)) {
                continue;
            }

            seen.addAll(keys);
            result.add(car);
            if (result.size() >= limit) {
                break;
            }
        }

        return result;
    }

    private List<String> searchDuplicateKeys(CarEntity car) {
        List<String> keys = new ArrayList<>();
        if (car == null) {
            keys.add("");
            return keys;
        }

        String title = normalizeForDuplicateKey(car.getTitle());
        String location = normalizeForDuplicateKey(car.getLocation());
        String image = normalizeUrlForDuplicateKey(car.getImageUrl());

        if (!image.isBlank()
                && car.getYear() != null
                && car.getMileage() != null) {
            keys.add(String.join("|",
                    "image",
                    image,
                    valueForKey(car.getYear()),
                    valueForKey(car.getMileage())
            ));
        }

        String titleSignature = titleSignatureForDuplicateKey(title);
        if (!image.isBlank()
                && !titleSignature.isBlank()
                && car.getPriceValue() != null
                && car.getYear() != null
                && car.getMileage() != null) {
            keys.add(String.join("|",
                    "signature",
                    titleSignature,
                    valueForKey(car.getPriceValue()),
                    valueForKey(car.getYear()),
                    valueForKey(car.getMileage())
            ));
        }

        if (title.isBlank()) {
            keys.add("url:" + normalizeForDuplicateKey(car.getUrl()));
            return keys;
        }

        if (keys.isEmpty()) {
            keys.add(String.join("|",
                    title,
                    valueForKey(car.getPriceValue()),
                    valueForKey(car.getYear()),
                    valueForKey(car.getMileage()),
                    location
            ));
        }

        return keys;
    }

    private String titleSignatureForDuplicateKey(String normalizedTitle) {
        if (normalizedTitle == null || normalizedTitle.isBlank()) {
            return "";
        }

        String[] tokens = normalizedTitle.split("\\s+");
        int tokenCount = Math.min(tokens.length, 6);
        return String.join(" ", List.of(tokens).subList(0, tokenCount));
    }

    private String valueForKey(Object value) {
        return value == null ? "-" : value.toString();
    }

    private String normalizeForDuplicateKey(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }

        String normalized = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase()
                .replaceAll("[^a-z0-9]+", " ")
                .trim();

        return normalized.replaceAll("\\s+", " ");
    }

    private String normalizeUrlForDuplicateKey(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }

        return value.toLowerCase(Locale.ROOT)
                .replaceAll("[?#].*$", "")
                .replaceAll("/+", "/")
                .trim();
    }

    private boolean isSearchableCar(CarEntity car) {
        if (car == null) {
            return false;
        }

        if (!"TIPCARS".equalsIgnoreCase(valueForKey(car.getSource()))) {
            return true;
        }

        String url = valueForKey(car.getUrl()).toLowerCase(Locale.ROOT).replaceAll("[?#].*$", "");
        if (!url.matches("https://www\\.tipcars\\.com/.+-\\d+\\.html")) {
            return false;
        }

        if (isStaleTipCarsRecord(car)) {
            return false;
        }

        String urlBrand = extractTipCarsUrlBrand(url);
        String carBrand = normalizeBrandForComparison(car.getBrand());

        return urlBrand == null || carBrand == null || urlBrand.equals(carBrand);
    }

    private boolean isStaleTipCarsRecord(CarEntity car) {
        LocalDateTime createdAt = car.getCreatedAt();
        return createdAt != null && createdAt.isBefore(LocalDateTime.now().minusDays(TIPCARS_SEARCH_MAX_AGE_DAYS));
    }

    private String extractTipCarsUrlBrand(String url) {
        Matcher matcher = Pattern.compile("tipcars\\.com/([^/]+)/").matcher(valueForKey(url).toLowerCase(Locale.ROOT));
        if (!matcher.find()) {
            return null;
        }

        return normalizeTipCarsUrlBrand(matcher.group(1));
    }

    private String normalizeTipCarsUrlBrand(String value) {
        String normalized = normalizeBrandForComparison(value);
        if (normalized == null) {
            return null;
        }

        if (normalized.startsWith("mercedes_benz") || normalized.startsWith("mercedes")) return "mercedes";
        if (normalized.startsWith("volkswagen") || normalized.startsWith("vw")) return "volkswagen";
        if (normalized.startsWith("skoda")) return "skoda";
        if (normalized.startsWith("citroen")) return "citroen";
        if (normalized.startsWith("renault")) return "renault";
        if (normalized.startsWith("peugeot")) return "peugeot";
        if (normalized.startsWith("toyota")) return "toyota";
        if (normalized.startsWith("audi")) return "audi";
        if (normalized.startsWith("bmw")) return "bmw";
        if (normalized.startsWith("ford")) return "ford";
        if (normalized.startsWith("opel")) return "opel";
        if (normalized.startsWith("seat")) return "seat";
        if (normalized.startsWith("hyundai")) return "hyundai";
        if (normalized.startsWith("kia")) return "kia";
        if (normalized.startsWith("nissan")) return "nissan";
        if (normalized.startsWith("fiat")) return "fiat";
        if (normalized.startsWith("honda")) return "honda";
        if (normalized.startsWith("volvo")) return "volvo";
        if (normalized.startsWith("dacia")) return "dacia";
        if (normalized.startsWith("mazda")) return "mazda";
        if (normalized.startsWith("subaru")) return "subaru";
        if (normalized.startsWith("mitsubishi")) return "mitsubishi";
        if (normalized.startsWith("alfa_romeo")) return "alfa_romeo";
        if (normalized.startsWith("land_rover")) return "land_rover";

        return normalized;
    }

    private String normalizeBrandForComparison(String value) {
        String normalized = normalizeForDuplicateKey(value).replace(' ', '_');
        if (normalized.isBlank()) {
            return null;
        }

        return switch (normalized) {
            case "mercedes_benz", "mercedes" -> "mercedes";
            case "volkswagen", "vw" -> "volkswagen";
            case "skoda" -> "skoda";
            case "citroen" -> "citroen";
            case "alfa_romeo" -> "alfa_romeo";
            case "land_rover" -> "land_rover";
            default -> normalized;
        };
    }

    private boolean looksLikeRenault(CarEntity car) {
        if (car == null) {
            return false;
        }

        String title = car.getTitle() == null ? "" : car.getTitle().toUpperCase();
        String brand = car.getBrand() == null ? "" : car.getBrand().toUpperCase();

        return brand.contains("RENAULT")
                || title.contains("RENAULT")
                || title.contains("CLIO")
                || title.contains("MEGANE")
                || title.contains("MÉGANE")
                || title.contains("SCENIC")
                || title.contains("FLUENCE")
                || title.contains("LAGUNA")
                || title.contains("CAPTUR")
                || title.contains("KADJAR")
                || title.contains("KOLEOS")
                || title.contains("TWINGO");
    }
}
