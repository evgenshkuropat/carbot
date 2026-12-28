package com.yourapp.carbot.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.HashSet;
import java.util.regex.Pattern;

@Component
public class FavoritePriceReader {
    private final BazosParser bazos;

    public FavoritePriceReader(BazosParser bazos) {
        this.bazos = bazos;
    }

    static boolean allowed(String source, String url) {
        if (url == null || source == null || url.contains("\\") || url.contains("..")) return false;
        return switch (source) {
            case "BAZOS" -> url.matches("https://auto\\.bazos\\.cz/inzerat/\\d+/[^/?#]+\\.php");
            case "SBAZAR" -> url.matches("https://www\\.sbazar\\.cz/inzerat/\\d+(?:-[^/?#]*)?");
            case "SAUTO" -> url.matches("https://www\\.sauto\\.cz/osobni/detail/[^?#]+/\\d+");
            case "AUTOESA" -> url.matches("https://www\\.autoesa\\.cz/[^?#]+/\\d+");
            case "TOYOTA_PROVERENE" -> url.matches("https://proverenevozy\\.toyota\\.cz/nabidka/[^?#]+/\\d+");
            case "TIPCARS" -> url.matches("https://www\\.tipcars\\.com/[^?#]+-\\d+\\.html");
            default -> false;
        };
    }

    Integer read(String source, String url) throws IOException {
        if (!allowed(source, url) || ("BAZOS".equals(source) && bazos.accessPaused())) return null;
        var response = Jsoup.connect(url).followRedirects(false).ignoreHttpErrors(true)
                .timeout(8000).maxBodySize(3_000_000).execute();
        if (response.statusCode() == 403 || response.statusCode() == 429) {
            if ("BAZOS".equals(source)) bazos.pauseAfterAccessBlock(url);
            throw new Blocked();
        }
        if (response.statusCode() == 404 || response.statusCode() == 410) throw new Removed();
        if (response.statusCode() != 200) return null;
        Document doc = response.parse();
        if (doc.title().matches("(?i).*(access denied|forbidden|captcha|403 forbidden).*")) {
            if ("BAZOS".equals(source)) bazos.pauseAfterAccessBlock(url);
            throw new Blocked();
        }
        return extract(source, doc);
    }

    static class Removed extends IOException {}
    static class Blocked extends IOException {}

    private static final Pattern PRICE = Pattern.compile(
            "(?iu)^\\s*(?:cena\\s*:?\\s*)?(\\d{5,8}|\\d{1,3}(?:[ .]\\d{3}){1,2})(?:[.,]00)?\\s*(Kč|Kc|CZK)?(?:\\s+s DPH)?\\s*$");

    static Integer extract(String source, Document doc) {
        doc.select("aside, [class*=related], [class*=recommend], [class*=similar], [data-testid*=similar], [class*=installment], [class*=monthly], [class*=leasing], .car_item").remove();
        if (doc.title().matches("(?iu).*(inzerát (byl )?(smazán|odstraněn|nenalezen)|inzerát již není aktivní|stránka nenalezena).*"))
            return null;
        if (doc.selectFirst("meta[itemprop=priceCurrency]:not([content=CZK]), meta[property=product:price:currency]:not([content=CZK])") != null)
            return null;
        var structured = doc.select("meta[property=product:price:amount], meta[itemprop=price], [itemprop=price][content]");
        if (!structured.isEmpty()) return unique(structured, true);
        if ("TOYOTA_PROVERENE".equals(source)) {
            String title = doc.select("meta[property=og:title]").attr("content") + " " + doc.title();
            var matches = Pattern.compile("(?iu)(?<!\\d)(\\d{5,8}|\\d{1,3}(?:[ .]\\d{3}){1,2})\\s*(?:Kč|Kc|CZK)\\s+s\\s+DPH\\b")
                    .matcher(title.replace('\u00a0', ' '));
            var values = new HashSet<Integer>();
            while (matches.find()) {
                int price = Integer.parseInt(matches.group(1).replaceAll("\\D", ""));
                if (price >= 30_000 && price <= 20_000_000) values.add(price);
            }
            if (!values.isEmpty()) return values.size() == 1 ? values.iterator().next() : null;
        }
        // Never scan the whole page for arbitrary numbers, installments or related cars.
        return switch (source) {
            case "BAZOS" -> unique(doc.select(".listadvlevo tr:has(td:matchesOwn((?i)^\\s*cena\\s*:?\\s*$)) td:last-child"), false);
            case "TOYOTA_PROVERENE" -> unique(doc.select("[itemprop=price], .detail-price, .vehicle-price"), false);
            case "AUTOESA" -> unique(doc.select("[itemprop=price], .detail_price .price, .car_detail__price"), false);
            default -> unique(doc.select("[itemprop=price], [data-testid=price], [data-test=price], .price, .Price, .advert-price"), false);
        };
    }

    private static Integer unique(Iterable<Element> elements, boolean structured) {
        var values = new HashSet<Integer>();
        for (Element el : elements) {
            if (el.closest("a[href]") != null) continue;
            var match = PRICE.matcher((structured ? el.attr("content") : el.text()).replace('\u00a0',' ').replace('\u202f',' '));
            if (!match.matches() || (!structured && match.group(2) == null)) continue;
            int value = Integer.parseInt(match.group(1).replaceAll("\\D", ""));
            if (value >= 30_000 && value <= 20_000_000) values.add(value);
        }
        return values.size() == 1 ? values.iterator().next() : null;
    }
}
