package com.basalam.basalam;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Only these documented buyer/read endpoints (plus the single guarded invoice payment call)
 * may ever be invoked. Vendor/admin endpoints and /expenses are intentionally absent.
 */
public final class AllowList {
    private record Rule(String method, Pattern path) {}

    private static final List<Rule> RULES = List.of(
            new Rule("POST", Pattern.compile("^/v1/products/search$")),
            new Rule("GET", Pattern.compile("^/v2/products$")),
            new Rule("GET", Pattern.compile("^/v1/products/\\d+$")),
            new Rule("GET", Pattern.compile("^/v1/categories$")),
            new Rule("GET", Pattern.compile("^/v1/shipping/profile-products/\\d+/shipping-info$")),
            new Rule("GET", Pattern.compile("^/v1/users/me$")),
            new Rule("POST", Pattern.compile("^/v1/users/\\d+/balance$")),
            new Rule("GET", Pattern.compile("^/v1/baskets$")),
            new Rule("GET", Pattern.compile("^/v1/invoices/unpaid$")),
            new Rule("GET", Pattern.compile("^/v1/invoices/payable$")),
            new Rule("GET", Pattern.compile("^/v1/customer-orders$")),
            new Rule("GET", Pattern.compile("^/v1/customer-orders/\\d+$")),
            new Rule("POST", Pattern.compile("^/v1/invoices/\\d+/payments$"))
    );

    private AllowList() {}

    public static boolean isAllowed(String method, String path) {
        for (Rule rule : RULES) {
            if (rule.method.equalsIgnoreCase(method) && rule.path.matcher(path).matches()) {
                return true;
            }
        }
        return false;
    }
}
