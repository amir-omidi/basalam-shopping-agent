package com.basalam;

import com.basalam.basalam.AllowList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AllowListTest {
    @Test
    void allowsDocumentedBuyerReads() {
        assertTrue(AllowList.isAllowed("POST", "/v1/products/search"));
        assertTrue(AllowList.isAllowed("GET", "/v2/products"));
        assertTrue(AllowList.isAllowed("GET", "/v1/products/123"));
        assertTrue(AllowList.isAllowed("GET", "/v1/categories"));
        assertTrue(AllowList.isAllowed("GET", "/v1/shipping/profile-products/123/shipping-info"));
        assertTrue(AllowList.isAllowed("GET", "/v1/users/me"));
        assertTrue(AllowList.isAllowed("POST", "/v1/users/4242/balance"));
        assertTrue(AllowList.isAllowed("GET", "/v1/baskets"));
        assertTrue(AllowList.isAllowed("GET", "/v1/invoices/unpaid"));
        assertTrue(AllowList.isAllowed("GET", "/v1/invoices/payable"));
        assertTrue(AllowList.isAllowed("GET", "/v1/customer-orders"));
        assertTrue(AllowList.isAllowed("POST", "/v1/invoices/55/payments"));
    }

    @Test
    void neverAllowsWalletExpenseEndpoint() {
        assertFalse(AllowList.isAllowed("POST", "/v1/users/4242/expenses"));
        assertFalse(AllowList.isAllowed("GET", "/v1/users/4242/expenses"));
    }

    @Test
    void neverAllowsVendorOrAdminEndpoints() {
        assertFalse(AllowList.isAllowed("GET", "/v1/vendors/55/products"));
        assertFalse(AllowList.isAllowed("POST", "/v1/vendors/55/products"));
        assertFalse(AllowList.isAllowed("GET", "/v1/users/4242/transactions"));
        assertFalse(AllowList.isAllowed("POST", "/v1/products"));
        assertFalse(AllowList.isAllowed("DELETE", "/v1/products/123"));
        assertFalse(AllowList.isAllowed("GET", "/v1/invoices/55/payments"));
    }

    @Test
    void rejectsPathTraversalOrInjectedSegments() {
        assertFalse(AllowList.isAllowed("POST", "/v1/invoices/55/payments/../../expenses"));
        assertFalse(AllowList.isAllowed("POST", "/v1/users/1/balance/extra"));
        assertFalse(AllowList.isAllowed("POST", "/v1/products/search?x=1"));
    }

    @Test
    void neverAllowsUndocumentedTokenOrRefreshEndpoints() {
        assertFalse(AllowList.isAllowed("POST", "/v1/auth/refresh"));
        assertFalse(AllowList.isAllowed("POST", "/v1/users/me/refresh"));
        assertFalse(AllowList.isAllowed("POST", "/v1/token/refresh"));
        assertFalse(AllowList.isAllowed("GET", "/v1/auth/token"));
        assertFalse(AllowList.isAllowed("POST", "/v1/login"));
    }
}
