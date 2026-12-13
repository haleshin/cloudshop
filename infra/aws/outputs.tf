output "receipt_function_name" {
  description = "Used by the deploy job's smoke test (aws lambda invoke)."
  value       = aws_lambda_function.receipt.function_name
}

output "receipt_function_arn" {
  value = aws_lambda_function.receipt.arn
}

output "files_bucket" {
  description = "Bucket for orders and receipts. Used by the deploy job's federation smoke test."
  value       = aws_s3_bucket.files.bucket
}

output "api_role_arn" {
  description = "Role the API assumes through Entra federation."
  value       = aws_iam_role.api.arn
}

output "entra_oidc_provider_arn" {
  description = "IAM OIDC provider that trusts the tenant's Entra ID tokens."
  value       = aws_iam_openid_connect_provider.entra.arn
}

output "receipt_callback_secret_arn" {
  description = "ARN (not the value) of the Secrets Manager secret the receipt Lambda reads."
  value       = aws_secretsmanager_secret.receipt_callback.arn
}
