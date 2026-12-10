variable "app_permissions_boundary_arn" {
  description = "Permissions boundary for cloudshop-app-* roles, created by the bootstrap (GitHub variable AWS_APP_BOUNDARY_ARN)."
  type        = string

  validation {
    condition     = can(regex("^arn:aws:iam::[0-9]{12}:policy/cloudshop-app-boundary$", var.app_permissions_boundary_arn))
    error_message = "app_permissions_boundary_arn must be the ARN of the cloudshop-app-boundary policy."
  }
}

variable "lambda_jar_path" {
  description = "Path to the receipt Lambda jar (functions/receipt/target/receipt.jar, or the downloaded receipt-jar artifact in CI)."
  type        = string

  validation {
    condition     = endswith(var.lambda_jar_path, ".jar")
    error_message = "lambda_jar_path must point to a .jar file."
  }
}

variable "azure_tfstate_account" {
  description = "Storage account holding the Azure stack's state (GitHub variable AZURE_TFSTATE_ACCOUNT)."
  type        = string
}

variable "azure_tfstate_container" {
  description = "Blob container holding the Azure stack's state (GitHub variable AZURE_TFSTATE_CONTAINER)."
  type        = string
}
