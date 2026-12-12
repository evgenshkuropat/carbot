package com.yourapp.carbot.service;

import java.util.regex.Pattern;

final class PeugeotE2008 {
    static final Pattern MODEL = Pattern.compile("\\bpeugeot[\\s\\p{Pd}]+e[\\s\\p{Pd}]*2008\\b", Pattern.CASE_INSENSITIVE);

    private PeugeotE2008() {
    }
}
