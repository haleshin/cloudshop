package io.github.haleshin.cloudshop.receipt;

import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;

/**
 * The callback secret from Secrets Manager ({@code RECEIPT_CALLBACK_SECRET_ARN}). Fetched on first use
 * and then kept for the life of the container, so a warm Lambda makes no Secrets Manager call.
 * The value is never logged, and {@link #toString} shows only the ARN.
 */
final class SecretsManagerSecret implements SecretSource {

    private final SecretsManagerClient client;
    private final String arn;
    private volatile String cached;

    SecretsManagerSecret(SecretsManagerClient client, String arn) {
        this.client = client;
        this.arn = arn;
    }

    @Override
    public String get() {
        String value = cached;
        if (value == null) {
            synchronized (this) {
                if (cached == null) {
                    String fetched = client.getSecretValue(r -> r.secretId(arn)).secretString();
                    if (fetched == null || fetched.isEmpty()) {
                        throw new IllegalStateException("the callback secret " + arn + " has no string value");
                    }
                    cached = fetched;
                }
                value = cached;
            }
        }
        return value;
    }

    @Override
    public String toString() {
        return "SecretsManagerSecret[" + arn + "]";
    }
}
