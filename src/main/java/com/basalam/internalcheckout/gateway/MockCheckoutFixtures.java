package com.basalam.internalcheckout.gateway;

import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Fully synthetic mock responses shaped after the prior research fixtures. They are not
 * evidence of live Basalam server behavior and contain no real user or account data.
 */
public final class MockCheckoutFixtures {
    private static final Map<String, JsonNode> FIXTURES = build();

    private MockCheckoutFixtures() {}

    public static JsonNode forOperation(String operationId) {
        JsonNode node = FIXTURES.get(operationId);
        if (node == null) {
            return Json.parse("{\"mock\":true,\"note\":\"No fixture registered for this operation.\"}");
        }
        return node.deepCopy();
    }

    private static Map<String, JsonNode> build() {
        Map<String, JsonNode> f = new LinkedHashMap<>();
        f.put("internal.basket.read", Json.parse("""
                {"id":7001,"itemCount":1,"showRecipientMobile":false,"deliveryMethod":"post",
                 "payableAmount":250000,"totalPrice":250000,"credit":300000,"optionCode":null,
                 "serviceFee":{"applied":false,"amount":0},
                 "costs":{"products":{"base":240000,"discount":0,"grand":240000},
                          "delivery":{"base":10000,"discount":0,"grand":10000},
                          "total":{"base":250000,"discount":0,"credit":0,"grand":250000}},
                 "items":[{"id":501,"productId":10001,"variationId":20001,"quantity":1,
                           "title":"Mock product (not a real listing)","vendorId":3001,"price":240000,
                           "totalPrice":240000,"isAvailable":true,"stock":5}],
                 "payDrivers":{"vendorBalance":{"amount":0}},"errors":[]}
                """));
        f.put("internal.basket.summary", Json.parse("""
                {"id":7001,"itemCount":1,"payableAmount":250000,"credit":300000,
                 "costs":{"total":{"grand":250000}},"errors":[]}
                """));
        f.put("internal.basket.items", Json.parse("""
                {"items":[{"id":501,"productId":10001,"variationId":20001,"quantity":1,
                           "title":"Mock product (not a real listing)","isAvailable":true,"stock":5}]}
                """));
        f.put("internal.basket.add-item", Json.parse("""
                {"id":502,"productId":10001,"variationId":20001,"quantity":2,
                 "title":"Mock added product","price":100000,"totalPrice":200000,
                 "isAvailable":true,"stock":5}
                """));
        f.put("internal.basket.add-batch", Json.parse("""
                {"items":[{"productId":10001,"variationId":20001,"quantity":1}],"type":"default"}
                """));
        f.put("internal.basket.delete-item", Json.parse("{\"id\":502,\"deleted\":true}"));
        f.put("internal.basket.inactive-list", Json.parse("{\"items\":[]}"));
        f.put("internal.basket.inactive-restore", Json.parse("{\"id\":501,\"restored\":true}"));
        f.put("internal.shipping.rates.read", Json.parse("""
                {"rates":[{"id":801,"title":"Mock Post","price":10000,"deliveryMethod":"post","selected":true},
                           {"id":802,"title":"Mock Express","price":25000,"deliveryMethod":"express","selected":false}]}
                """));
        f.put("internal.shipping.rates.select", Json.parse("""
                {"accepted":true,"selection":{"rateId":801,"deliveryMethod":"post"}}
                """));
        f.put("internal.address.read", Json.parse("""
                {"addresses":[{"id":401,"name":"Mock Recipient","mobile":"09xxxxxxxxx",
                               "province":"Mock Province","city":"Mock City","address":"Mock address"}]}
                """));
        f.put("internal.address.delete", Json.parse("{\"id\":401,\"deleted\":true}"));
        f.put("internal.address.select", Json.parse("{\"accepted\":true,\"addressId\":401}"));
        f.put("internal.delivery.select", Json.parse("{\"accepted\":true,\"deliveryMethod\":\"post\"}"));
        f.put("internal.factor.create", Json.parse("{\"id\":9001,\"userId\":123,\"vendorId\":3001}"));
        String factor = """
                {"id":9001,"userId":123,"vendorId":3001,"status":{"code":7,"title":"UNPAID"},
                 "costs":{"products":{"base":240000,"discount":0,"grand":240000},
                          "delivery":{"base":10000,"discount":0,"grand":10000},
                          "total":{"base":250000,"discount":0,"credit":0,"grand":250000}},
                 "items":[{"id":601,"product_id":10001,"variation_id":20001,"quantity":1,
                           "title":"Mock factor product"}],
                 "order":{"id":9002,"payableAmount":250000,"totalPrice":250000,"credit":300000,
                          "optionCode":null,"serviceFee":{"applied":false,"amount":0},
                          "payDrivers":{},"vendors":[{"id":3001,"owner":{"hashId":"mock-vendor-owner-hash"}}]}}
                """;
        f.put("internal.factor.add-items", Json.parse(factor));
        f.put("internal.factor.get", Json.parse(factor));
        f.put("internal.factor.delete", Json.parse("{\"id\":9001,\"deleted\":true}"));
        String invoice = """
                {"id":7002,"status":{"code":7,"title":"UNPAID"},"payableAmount":250000,"totalPrice":250000,
                 "credit":300000,"optionCode":null,"serviceFee":{"applied":false,"amount":0},
                 "deliveryMethod":"post",
                 "costs":{"products":{"base":240000,"discount":0,"grand":240000},
                          "delivery":{"base":10000,"discount":0,"grand":10000},
                          "total":{"base":250000,"discount":0,"credit":0,"grand":250000}},
                 "items":[{"id":501,"productId":10001,"variationId":20001,"quantity":1,
                           "title":"Mock product (not a real listing)","vendorId":3001,"price":240000,"totalPrice":240000}],
                 "address":{"id":401,"name":"Mock Recipient","mobile":"09xxxxxxxxx",
                            "province":"Mock Province","city":"Mock City","address":"Mock address"},
                 "payDrivers":{},"vendors":[{"id":3001,"owner":{"hashId":"mock-vendor-owner-hash"}}]}
                """;
        f.put("internal.invoice.get", Json.parse(invoice));
        String invoiceList = """
                {"data":[{"id":7002,"payableAmount":250000,"status":{"code":7,"title":"UNPAID"}}],
                 "pagination":{"page":1,"perPage":20,"total":1}}
                """;
        f.put("internal.invoice.payable", Json.parse(invoiceList));
        f.put("internal.invoice.unpaid", Json.parse(invoiceList));
        f.put("internal.invoice.payment-drivers", Json.parse("""
                {"drivers":{"main":[
                   {"id":2,"title":"Wallet (mock)","description":"Synthetic wallet driver; not a live eligibility result","isActive":true,"icon":""},
                   {"id":1,"title":"Online gateway (mock)","description":"Synthetic gateway driver","isActive":true,"icon":""},
                   {"id":8,"title":"Vendor balance (mock)","description":"Synthetic vendor balance driver","isActive":true,"icon":""}],
                 "more":[{"id":7,"title":"SalamPay (mock)","description":"Synthetic credit driver","isActive":true,"icon":""}],
                 "modal":[]}}
                """));
        f.put("internal.invoice.payment", Json.parse("""
                {"url":"https://mock.invalid/cart/payment/result?success=true&invoiceId=7002"}
                """));
        f.put("internal.factor.payment", Json.parse("""
                {"url":"https://mock.invalid/account/chats/factor/payment/result?success=true&invoiceId=9002"}
                """));
        f.put("internal.invoice.delete", Json.parse("{\"id\":7002,\"deleted\":true}"));
        f.put("official.basket.read", Json.parse("""
                {"id":7001,"item_count":1,"show_recipient_mobile":false,"delivery_method":"post",
                 "costs":{"products":{"base":240000,"discount":0,"grand":240000},
                          "delivery":{"base":10000,"discount":0,"grand":10000},
                          "total":{"base":250000,"discount":0,"credit":0,"grand":250000}},
                 "errors":[],"error_count":0,"coupon":null,"option_code":null,
                 "address":{"id":401,"name":"Mock Recipient","mobile":"09xxxxxxxxx",
                            "province":"Mock Province","city":"Mock City","address":"Mock address"},
                 "vendors":[{"id":3001,"title":"Mock Vendor","owner":{"hash_id":"mock-vendor-owner-hash"}}]}
                """));
        String officialInvoices = """
                {"data":[{"id":7002,"amount":250000,"status":"payable","created_at":"2026-01-01T00:00:00Z"}],
                 "pagination":{"page":1,"per_page":20,"total":1}}
                """;
        f.put("official.invoice.payable", Json.parse(officialInvoices));
        f.put("official.invoice.unpaid", Json.parse("""
                {"data":[{"id":7002,"amount":250000,"status":"unpaid","created_at":"2026-01-01T00:00:00Z"}],
                 "pagination":{"page":1,"per_page":20,"total":1}}
                """));
        f.put("official.invoice.payment", Json.parse("""
                {"url":"https://mock.invalid/official/payment/callback?payment_id=999","payment_id":999}
                """));
        f.put("official.wallet.balance", Json.parse("[300000,50000]"));
        f.put("official.wallet.spend-credit", Json.parse("""
                {"id":424242,"created_at":"2026-01-01T00:00:00Z","updated_at":"2026-01-01T00:00:00Z",
                 "deleted_at":null,"amount":10000,"description":"Mock only - Spend Credit contract test",
                 "user_id":123,"client_id":1,"reference_id":456,"reason":null,"rollback_reason":null,
                 "items":[],"references":[]}
                """));
        f.put("official.customer-orders.list", Json.parse("""
                {"data":[{"id":8001,"hash_id":"mock-order-hash","amount":250000,
                          "paid_at":"2026-01-01T00:00:00Z","created_at":"2026-01-01T00:00:00Z",
                          "customer":{"id":123},"parcels":[]}],
                 "next_cursor":null,"previous_cursor":null}
                """));
        f.put("official.customer-orders.get", Json.parse("""
                {"id":8001,"hash_id":"mock-order-hash","amount":250000,
                 "paid_at":"2026-01-01T00:00:00Z","created_at":"2026-01-01T00:00:00Z",
                 "customer":{"id":123},"parcels":[]}
                """));
        f.put("official.pay-methods", Json.parse("""
                {"data":[{"id":"mock","title":"Mock gateway","enabled":true}],
                 "methods":[{"id":"mock","title":"Mock gateway","enabled":true}]}
                """));
        return Map.copyOf(f);
    }
}
