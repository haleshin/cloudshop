package io.github.haleshin.cloudshop.receipt;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.S3Event;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3EventNotificationRecord;

import java.util.List;
import java.util.Map;

/**
 * Receives an S3 event and logs the bucket and key of each record.
 * A no-op for now: in Step 4 it will turn an order JSON into a PDF receipt.
 */
public class ReceiptHandler implements RequestHandler<S3Event, Map<String, String>> {

    @Override
    public Map<String, String> handleRequest(S3Event event, Context context) {
        LambdaLogger log = context.getLogger();

        // An empty payload ({}), as in a manual "aws lambda invoke", has no Records.
        List<S3EventNotificationRecord> records =
                event == null || event.getRecords() == null ? List.of() : event.getRecords();

        log.log("Received " + records.size() + " record(s)");
        for (S3EventNotificationRecord record : records) {
            // S3 URL-encodes keys in events ("order 1.json" arrives as "order+1.json").
            log.log("bucket=" + record.getS3().getBucket().getName()
                    + " key=" + record.getS3().getObject().getUrlDecodedKey());
        }

        return Map.of("status", "ok");
    }
}
