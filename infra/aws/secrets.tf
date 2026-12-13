# ---------------------------------------------------------------------------
# Receipt-callback secret, AWS side. The receipt Lambda signs its callback to
# the API (HMAC-SHA256) with it; the API checks the signature with the same
# value from Key Vault. One value, made once in infra/azure (random_password),
# read here from the Azure state. It sits in both stacks' state, which only
# the private state buckets hold.
# The Lambda gets the secret's ARN, never the value, and reads it at run time.
# ---------------------------------------------------------------------------

resource "aws_secretsmanager_secret" "receipt_callback" {
  #checkov:skip=CKV_AWS_149:The AWS-managed key (aws/secretsmanager) encrypts it; a customer-managed KMS key costs money and needs kms:Decrypt on the Lambda role.
  #checkov:skip=CKV2_AWS_57:No rotation here: infra/azure owns the value and Key Vault must hold the same one. Rotating = a new random_password, then both stacks applied.
  name        = "cloudshop-receipt-callback"
  description = "HMAC key for the receipt Lambda's callback to the API. Value from the Azure stack."

  # Delete at once, no 7-30 day recovery window: Step 5's destroy frees the
  # name, so a later deploy can create it again. The value also lives in Azure.
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "receipt_callback" {
  secret_id     = aws_secretsmanager_secret.receipt_callback.id
  secret_string = sensitive(local.azure.receipt_callback_secret)
}
