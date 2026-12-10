output "receipt_function_name" {
  description = "Used by the deploy job's smoke test (aws lambda invoke)."
  value       = aws_lambda_function.receipt.function_name
}

output "receipt_function_arn" {
  value = aws_lambda_function.receipt.arn
}
