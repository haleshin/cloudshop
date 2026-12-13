package io.github.haleshin.cloudshop.receipt;

/** The callback secret. Secrets Manager in the cloud ({@link SecretsManagerSecret}), a constant in tests. */
@FunctionalInterface
interface SecretSource {

    String get();
}
