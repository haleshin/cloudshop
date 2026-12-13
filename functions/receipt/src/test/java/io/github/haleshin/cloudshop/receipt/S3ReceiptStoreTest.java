package io.github.haleshin.cloudshop.receipt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;

/** The real S3 store against a stand-in S3Client: what request would go to S3. */
class S3ReceiptStoreTest {

    @Test
    void theReceiptIsWrittenAsAPdf() throws Exception {
        List<PutObjectRequest> puts = new ArrayList<>();
        List<byte[]> bodies = new ArrayList<>();
        InvocationHandler fake = (proxy, method, args) -> {
            if (method.getName().equals("putObject") && args[0] instanceof PutObjectRequest request) {
                puts.add(request);
                try (var in = ((RequestBody) args[1]).contentStreamProvider().newStream()) {
                    bodies.add(in.readAllBytes());
                }
                return PutObjectResponse.builder().build();
            }
            if (method.isDefault()) {
                // The SDK's convenience overloads (a Consumer of the builder) build the request,
                // then call putObject(PutObjectRequest, RequestBody) above.
                return InvocationHandler.invokeDefault(proxy, method, args);
            }
            throw new UnsupportedOperationException(method.getName());
        };
        S3Client s3 = (S3Client) Proxy.newProxyInstance(
                S3Client.class.getClassLoader(), new Class<?>[] {S3Client.class}, fake);

        new S3ReceiptStore(s3).putReceipt("cloudshop-app-files-1", "receipts/x.pdf", new byte[] {'%', 'P', 'D', 'F'});

        assertEquals(1, puts.size());
        assertEquals("cloudshop-app-files-1", puts.get(0).bucket());
        assertEquals("receipts/x.pdf", puts.get(0).key());
        assertEquals("application/pdf", puts.get(0).contentType());
        assertArrayEquals(new byte[] {'%', 'P', 'D', 'F'}, bodies.get(0));
    }
}
