package io.github.haleshin.cloudshop.receipt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OrderKeyTest {

    private static final String ID = "3f2b8c1e-9a4d-4e7f-8b6a-0c1d2e3f4a5b";

    @Test
    void aRealOrderKeyGivesItsId() {
        assertEquals(Optional.of(ID), OrderKey.orderId("orders/" + ID + ".json"));
        assertEquals("receipts/" + ID + ".pdf", OrderKey.receiptKey(ID));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "orders/federation-probe.json",                              // the Step 3 probe
            "receipts/3f2b8c1e-9a4d-4e7f-8b6a-0c1d2e3f4a5b.pdf",         // our own output
            "orders/x/3f2b8c1e-9a4d-4e7f-8b6a-0c1d2e3f4a5b.json",        // nested
            "orders/3F2B8C1E-9A4D-4E7F-8B6A-0C1D2E3F4A5B.json",          // the API writes lowercase
            "orders/3f2b8c1e-9a4d-4e7f-8b6a-0c1d2e3f4a5.json",           // one digit short
            "orders/3f2b8c1e-9a4d-4e7f-8b6a-0c1d2e3f4a5b.json.bak",
            "orders/3f2b8c1e-9a4d-4e7f-8b6a-0c1d2e3f4a5b.json\n",
            "xorders/3f2b8c1e-9a4d-4e7f-8b6a-0c1d2e3f4a5b.json",
            "orders/.json",
            ""})
    void anythingElseIsSkipped(String key) {
        assertTrue(OrderKey.orderId(key).isEmpty(), key);
    }

    @Test
    void nullIsSkipped() {
        assertTrue(OrderKey.orderId(null).isEmpty());
    }
}
