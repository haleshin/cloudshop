package io.github.haleshin.cloudshop.receipt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.events.S3Event;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3BucketEntity;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3Entity;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3EventNotificationRecord;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3ObjectEntity;

class ReceiptHandlerTest {

    private static final String BUCKET = "cloudshop-app-files-000000000000";
    private static final String ID = "3f2b8c1e-9a4d-4e7f-8b6a-0c1d2e3f4a5b";
    private static final String ORDER_KEY = "orders/" + ID + ".json";
    private static final String RECEIPT_KEY = "receipts/" + ID + ".pdf";

    /** An order file exactly as the API (and the deploy's synthetic order) writes it. */
    private static final String ORDER_JSON = """
            {"orderId":"%s","userId":"user-1","customerName":"Ada Lovelace",\
            "createdAt":"2026-12-13T09:05:00.000Z","currency":"USD",\
            "items":[{"productId":1,"title":"Essence Mascara Lash Princess","price":9.99,"quantity":2,"lineTotal":19.98}],\
            "total":19.98}""".formatted(ID);

    private final FakeStore store = new FakeStore();
    private final RecordingCallback callback = new RecordingCallback();
    private final ReceiptHandler handler = new ReceiptHandler(store, callback);

    @Test
    void anOrderBecomesAReceiptAndACallback() throws Exception {
        store.objects.put(ORDER_KEY, ORDER_JSON.getBytes(StandardCharsets.UTF_8));

        Map<String, String> result = handler.handleRequest(event(ORDER_KEY), new TestContext());

        assertEquals(Map.of("status", "ok", "processed", "1", "skipped", "0"), result);
        byte[] pdf = store.objects.get(RECEIPT_KEY);
        assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII));
        String text = ReceiptPdfTest.text(pdf);
        assertTrue(text.contains("Order ID: " + ID), text);
        assertTrue(text.contains("Total: 19.98 USD"), text);
        assertEquals(List.of(List.of(ID, "user-1", RECEIPT_KEY)), callback.calls);
    }

    @Test
    void theProbeAndOtherKeysAreSkippedWithoutTouchingS3() {
        TestContext context = new TestContext();

        Map<String, String> result = handler.handleRequest(
                event("orders/federation-probe.json", "orders/not+a+uuid.json"), context);

        assertEquals(Map.of("status", "ok", "processed", "0", "skipped", "2"), result);
        // Keys arrive URL-encoded and are logged decoded.
        assertEquals(List.of("skipped key=orders/federation-probe.json", "skipped key=orders/not a uuid.json"),
                context.texts());
        assertEquals(0, store.reads);
        assertTrue(callback.calls.isEmpty());
    }

    @Test
    void anOrderFileForAnotherIdIsSkipped() {
        String other = "00000000-0000-0000-0000-000000000009";
        store.objects.put(ORDER_KEY, ORDER_JSON.replace(ID, other).getBytes(StandardCharsets.UTF_8));
        TestContext context = new TestContext();

        Map<String, String> result = handler.handleRequest(event(ORDER_KEY), context);

        assertEquals(Map.of("status", "ok", "processed", "0", "skipped", "1"), result);
        assertTrue(context.texts().get(0).startsWith("skipped key=" + ORDER_KEY + " cause="), context.texts().toString());
        assertTrue(callback.calls.isEmpty());
        assertFalse(store.objects.containsKey(RECEIPT_KEY));
    }

    @Test
    void aFailedCallbackFailsTheInvocationSoLambdaRetries() {
        store.objects.put(ORDER_KEY, ORDER_JSON.getBytes(StandardCharsets.UTF_8));
        ReceiptHandler failing = new ReceiptHandler(store, (orderId, userId, receiptKey, log) -> {
            throw new CallbackFailedException("HTTP 503", null);
        });

        assertThrows(CallbackFailedException.class, () -> failing.handleRequest(event(ORDER_KEY), new TestContext()));
    }

    @Test
    void anEmptyEventIsOkAndNeedsNoAws() {
        // The real handler, with no AWS clients and no environment variables: the deploy's {} invoke.
        ReceiptHandler real = new ReceiptHandler();
        for (S3Event event : new S3Event[] {new S3Event(List.of()), new S3Event(), null}) {
            TestContext context = new TestContext();

            Map<String, String> result = real.handleRequest(event, context);

            assertEquals(Map.of("status", "ok", "processed", "0", "skipped", "0"), result);
            assertTrue(context.lines.isEmpty());
        }
    }

    private static S3Event event(String... keys) {
        List<S3EventNotificationRecord> records = new ArrayList<>();
        for (String key : keys) {
            records.add(record(key));
        }
        return new S3Event(records);
    }

    /** One S3 "ObjectCreated:Put" record, as S3 would send it (the key URL-encoded). */
    private static S3EventNotificationRecord record(String key) {
        S3Entity s3 = new S3Entity(
                "receipt-trigger",
                new S3BucketEntity(BUCKET, null, "arn:aws:s3:::" + BUCKET),
                new S3ObjectEntity(key, 123L, "etag", null, "0055AED6DCD90281E5"),
                "1.0");
        return new S3EventNotificationRecord(
                "eu-central-1", "ObjectCreated:Put", "aws:s3", "2026-12-13T09:05:01.000Z", "2.1",
                null, null, s3, null);
    }

    private static final class FakeStore implements ReceiptStore {
        final Map<String, byte[]> objects = new HashMap<>();
        int reads;

        @Override
        public byte[] getOrder(String bucket, String key) {
            assertEquals(BUCKET, bucket);
            reads++;
            byte[] body = objects.get(key);
            if (body == null) {
                throw new IllegalStateException("no such key " + key);
            }
            return body;
        }

        @Override
        public void putReceipt(String bucket, String key, byte[] pdf) {
            assertEquals(BUCKET, bucket);
            objects.put(key, pdf);
        }
    }

    private static final class RecordingCallback implements ReceiptCallback {
        final List<List<String>> calls = new ArrayList<>();

        @Override
        public int send(String orderId, String userId, String receiptKey, LambdaLogger log) {
            calls.add(List.of(orderId, userId, receiptKey));
            return 204;
        }
    }
}
