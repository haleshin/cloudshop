package io.github.haleshin.cloudshop.receipts;

import static io.github.haleshin.cloudshop.receipts.Hmac.VECTOR_BODY;
import static io.github.haleshin.cloudshop.receipts.Hmac.VECTOR_SIGNATURE;
import static io.github.haleshin.cloudshop.receipts.Hmac.VECTOR_TIMESTAMP;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CallbackSignatureTest {

    private static final Clock AT_VECTOR = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);
    private static final byte[] BODY = VECTOR_BODY.getBytes(StandardCharsets.UTF_8);

    private final CallbackSignature signature = new CallbackSignature(new ReceiptProperties("test-secret"), AT_VECTOR);

    @Test
    void theSharedTestVectorVerifies() {
        // The Lambda's tests sign the same input and expect the same hex: both sides agree.
        assertThat(Hmac.sign(VECTOR_TIMESTAMP, VECTOR_BODY)).isEqualTo(VECTOR_SIGNATURE);
        assertThat(signature.verify(VECTOR_TIMESTAMP, VECTOR_SIGNATURE, BODY)).isTrue();
    }

    @Test
    void aChangedBodyOrSignatureFails() {
        byte[] other = VECTOR_BODY.replace("user-1", "user-2").getBytes(StandardCharsets.UTF_8);
        assertThat(signature.verify(VECTOR_TIMESTAMP, VECTOR_SIGNATURE, other)).isFalse();
        String flipped = VECTOR_SIGNATURE.substring(0, VECTOR_SIGNATURE.length() - 1) + "6";
        assertThat(signature.verify(VECTOR_TIMESTAMP, flipped, BODY)).isFalse();
    }

    @Test
    void aSignatureForAnotherTimestampFails() {
        assertThat(signature.verify("1700000001", VECTOR_SIGNATURE, BODY)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {-300, 300})
    void fiveMinutesEitherWayIsAccepted(long offset) {
        String ts = Long.toString(1_700_000_000L + offset);
        assertThat(signature.verify(ts, Hmac.sign(ts, VECTOR_BODY), BODY)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(longs = {-301, 301, -1_700_000_000L})
    void olderOrNewerIsRefusedEvenWhenCorrectlySigned(long offset) {
        String ts = Long.toString(1_700_000_000L + offset);
        assertThat(signature.verify(ts, Hmac.sign(ts, VECTOR_BODY), BODY)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "8230691965d769825ee12300d5c1080a9c804f57c4530b73a724c4ab099e8997",
            "SHA256=8230691965d769825ee12300d5c1080a9c804f57c4530b73a724c4ab099e8997",
            "sha256=8230691965D769825EE12300D5C1080A9C804F57C4530B73A724C4AB099E8997",
            "sha256=8230691965d769825ee12300d5c1080a9c804f57c4530b73a724c4ab099e899",
            "sha256=",
            ""})
    void malformedSignaturesFail(String value) {
        assertThat(signature.verify(VECTOR_TIMESTAMP, value, BODY)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "-1700000000", "+1700000000", "1700000000.5", "99999999999999999999"})
    void malformedTimestampsFail(String value) {
        assertThat(signature.verify(value, VECTOR_SIGNATURE, BODY)).isFalse();
    }

    @Test
    void missingHeadersFail() {
        assertThat(signature.verify(null, VECTOR_SIGNATURE, BODY)).isFalse();
        assertThat(signature.verify(VECTOR_TIMESTAMP, null, BODY)).isFalse();
    }

    @Test
    void withoutASecretNothingVerifies() {
        for (String secret : new String[] {"", null}) {
            CallbackSignature none = new CallbackSignature(new ReceiptProperties(secret), AT_VECTOR);
            assertThat(none.verify(VECTOR_TIMESTAMP, VECTOR_SIGNATURE, BODY)).isFalse();
        }
    }

    @Test
    void thePropertiesNeverPrintTheSecret() {
        assertThat(new ReceiptProperties("test-secret").toString()).doesNotContain("test-secret");
    }
}
