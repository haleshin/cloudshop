package io.github.haleshin.cloudshop.receipt;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.CognitoIdentity;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.events.S3Event;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3BucketEntity;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3Entity;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3EventNotificationRecord;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3ObjectEntity;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReceiptHandlerTest {

    private final ReceiptHandler handler = new ReceiptHandler();

    @Test
    void logsBucketAndKeyOfEachRecord() {
        S3Event event = new S3Event(List.of(
                record("cloudshop-app-orders", "orders/order+1.json"),
                record("cloudshop-app-receipts", "receipts/r-2.pdf")));
        RecordingContext context = new RecordingContext();

        Map<String, String> result = handler.handleRequest(event, context);

        assertEquals(Map.of("status", "ok"), result);
        assertEquals(List.of(
                "Received 2 record(s)",
                "bucket=cloudshop-app-orders key=orders/order 1.json",
                "bucket=cloudshop-app-receipts key=receipts/r-2.pdf"), context.lines);
    }

    @Test
    void toleratesEmptyEvent() {
        for (S3Event event : new S3Event[] {new S3Event(List.of()), new S3Event(), null}) {
            RecordingContext context = new RecordingContext();

            Map<String, String> result = handler.handleRequest(event, context);

            assertEquals(Map.of("status", "ok"), result);
            assertEquals(List.of("Received 0 record(s)"), context.lines);
        }
    }

    /** One S3 "ObjectCreated:Put" record, as S3 would send it. */
    private static S3EventNotificationRecord record(String bucket, String key) {
        S3Entity s3 = new S3Entity(
                "receipt-trigger",
                new S3BucketEntity(bucket, null, "arn:aws:s3:::" + bucket),
                new S3ObjectEntity(key, 123L, "etag", null, "0055AED6DCD90281E5"),
                "1.0");
        return new S3EventNotificationRecord(
                "eu-central-1", "ObjectCreated:Put", "aws:s3", "2026-12-10T09:00:00.000Z", "2.1",
                null, null, s3, null);
    }

    /** A minimal Lambda context whose logger keeps the lines for the asserts. */
    private static final class RecordingContext implements Context {
        final List<String> lines = new ArrayList<>();

        private final LambdaLogger logger = new LambdaLogger() {
            @Override
            public void log(String message) {
                lines.add(message);
            }

            @Override
            public void log(byte[] message) {
                lines.add(new String(message, StandardCharsets.UTF_8));
            }
        };

        @Override public LambdaLogger getLogger() { return logger; }
        @Override public String getAwsRequestId() { return "test-request"; }
        @Override public String getLogGroupName() { return "/aws/lambda/cloudshop-receipt"; }
        @Override public String getLogStreamName() { return "test"; }
        @Override public String getFunctionName() { return "cloudshop-receipt"; }
        @Override public String getFunctionVersion() { return "$LATEST"; }
        @Override public String getInvokedFunctionArn() { return "arn:aws:lambda:eu-central-1:000000000000:function:cloudshop-receipt"; }
        @Override public CognitoIdentity getIdentity() { return null; }
        @Override public ClientContext getClientContext() { return null; }
        @Override public int getRemainingTimeInMillis() { return 15_000; }
        @Override public int getMemoryLimitInMB() { return 512; }
    }
}
