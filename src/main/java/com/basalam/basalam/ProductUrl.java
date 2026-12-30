package com.basalam.basalam;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates direct product URLs returned by authoritative Basalam API responses.
 *
 * <p>The URL is never constructed from a product id, title, or guessed slug. A response value is
 * accepted only when it is an absolute HTTP(S) URL on Basalam's own storefront host with a
 * concrete product path. Anything else is treated as unavailable ({@code null}).</p>
 */
public final class ProductUrl {
    private static final Pattern URL_IN_TEXT = Pattern.compile(
            "(?i)(?:(?:https?|ftp)://|www\\.|javascript:|data:|vbscript:|file:|//)[^\\s]+");
    private static final String UNTRUSTED_URL_PLACEHOLDER = "[لینک نامعتبر حذف شد]";

    private ProductUrl() {}

    /**
     * Replaces URL-like tokens in free text unless they pass the same canonical Basalam
     * validation. Non-URL text is left untouched. Never constructs or repairs a URL.
     */
    public static String sanitizeUntrustedUrls(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = URL_IN_TEXT.matcher(text);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            out.append(text, last, matcher.start());
            String candidate = stripTrailingPunctuation(matcher.group());
            if (validateOrNull(candidate) != null) {
                out.append(matcher.group());
            } else {
                out.append(UNTRUSTED_URL_PLACEHOLDER);
            }
            last = matcher.end();
        }
        out.append(text, last, text.length());
        return out.toString();
    }

    private static String stripTrailingPunctuation(String value) {
        int end = value.length();
        while (end > 0) {
            char c = value.charAt(end - 1);
            if (".,;:!?)]}»،؛".indexOf(c) >= 0) {
                end--;
            } else {
                break;
            }
        }
        return value.substring(0, end);
    }

    public static String validateOrNull(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.strip();
        if (value.isEmpty()) {
            return null;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c) || Character.isWhitespace(c)) {
                return null;
            }
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            return null;
        }
        if (uri.isOpaque() || uri.getRawUserInfo() != null) {
            return null;
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            return null;
        }
        String host = uri.getHost();
        if (host == null) {
            return null;
        }
        if (uri.getPort() != -1) {
            return null;
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (!normalizedHost.equals("basalam.com") && !normalizedHost.equals("www.basalam.com")) {
            return null;
        }
        String path = uri.getRawPath();
        if (path == null || path.isBlank() || "/".equals(path)) {
            return null;
        }
        return value;
    }
}
