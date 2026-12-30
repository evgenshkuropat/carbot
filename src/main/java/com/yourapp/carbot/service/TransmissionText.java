package com.yourapp.carbot.service;

import java.util.regex.Pattern;

final class TransmissionText {
    private static final String CONTROL = "(?:aut(?:omatick\\w*)?|man(?:u[aá]ln[ií])?)\\b\\.?";
    private static final String CLIMATE = "klima(?:tizace)?\\b";
    private static final Pattern EQUIPMENT = Pattern.compile(
            "(?iuU)\\b(?:" + CONTROL + "\\s*(?:(?:dvou|t[rř]i|[234])z[oó]n\\w*\\s+)?" + CLIMATE
                    + "|" + CLIMATE + "\\s+" + CONTROL
                    + "|" + CONTROL + "\\s+(?:sv[ií]cen[ií]|p[rř]ep[ií]n[aá]n[ií]|(?:zadn[ií] )?st[eě]ra[cč]|sv[eě]tla|parkov[aá]n[ií])\\b)");

    private TransmissionText() {}

    static String withoutEquipment(String text) {
        return EQUIPMENT.matcher(text).replaceAll(" ");
    }
}
