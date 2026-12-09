package dev.vitanative.library;

import java.util.List;
import java.util.Locale;

/** Maps the device language to a region on Sony's firmware support site. */
final class FirmwareLinks {
    private static final String DEFAULT = "en-us";
    private static final List<String> STOREFRONTS = List.of(
            DEFAULT, "en-ca", "en-gb", "fr-fr", "fr-ca", "ja-jp", "es-es", "de-de", "it-it", "nl-nl",
            "pt-pt", "pt-br", "ru-ru", "ko-kr", "fi-fi", "sv-se", "da-dk", "no-no", "pl-pl", "tr-tr");

    private FirmwareLinks() {}

    static String officialPage(Locale locale) {
        String language = locale.getLanguage();
        String storefront = language + "-" + locale.getCountry().toLowerCase(Locale.ROOT);
        if ("zh".equals(language)) {
            boolean traditional = switch (locale.getScript()) {
                case "Hant" -> true;
                case "Hans" -> false;
                default -> List.of("HK", "TW", "MO").contains(locale.getCountry());
            };
            storefront = traditional ? "zh-hant-hk" : "zh-hans-cn";
        } else if (!STOREFRONTS.contains(storefront)) {
            String prefix = ("nb".equals(language) || "nn".equals(language) ? "no" : language) + "-";
            storefront = STOREFRONTS.stream().filter(code -> code.startsWith(prefix)).findFirst().orElse(DEFAULT);
        }
        return "https://www.playstation.com/" + storefront + "/support/hardware/psvita/system-software/";
    }
}
