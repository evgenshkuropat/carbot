package com.yourapp.carbot.service;

import com.yourapp.carbot.entity.CarEntity;

import java.util.regex.Pattern;

/** Unambiguous model names take precedence over source labels and legacy records. */
public final class CarBodyType {
    private static final Pattern GMC_YUKON = Pattern.compile("(?i)\\bgmc\\s+yukon\\b");
    private static final Pattern IX20 = Pattern.compile("(?iuU)\\bix[\\s\\p{Pd}]*20\\b");
    private static final Pattern IX35 = Pattern.compile("(?iuU)\\bix[\\s\\p{Pd}]*35\\b");
    private static final Pattern PEUGEOT_2008 = Pattern.compile("(?iuU)\\bpeugeot[\\s\\p{Pd}]+2008\\b");
    private static final Pattern BMW_X = Pattern.compile("(?iuU)\\bbmw[\\s\\p{Pd}]*x[1-7]\\b");
    private static final Pattern OPEL_WAGON = Pattern.compile(
            "(?iuU)\\b(?:insignia|astra)\\b.*\\bsports?[\\s\\p{Pd}]*tourer\\b");

    private CarBodyType() {}

    static String modelOverride(String title) {
        if (title == null) return null;
        if (GMC_YUKON.matcher(title).find()) return "SUV";
        if (OPEL_WAGON.matcher(title).find()) return "WAGON";
        if (IX20.matcher(title).find()) return "MINIVAN";
        if (IX35.matcher(title).find() || BMW_X.matcher(title).find()
                || PEUGEOT_2008.matcher(title).find() || PeugeotE2008.MODEL.matcher(title).find()) {
            return "SUV";
        }
        return null;
    }

    public static String forListing(CarEntity car) {
        String override = modelOverride(car.getTitle());
        return override != null ? override : car.getCarType();
    }
}
