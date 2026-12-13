data "aws_caller_identity" "current" {}

# Outputs of the Azure stack (applied first). The AWS stack reads them straight
# from the Azure state blob, signing in to Azure with Entra ID: CI sets
# ARM_USE_OIDC=true and ARM_CLIENT_ID/TENANT_ID/SUBSCRIPTION_ID; on the laptop the
# Azure CLI login is used. Same as the infra/azure backend block.
data "terraform_remote_state" "azure" {
  backend = "azurerm"

  config = {
    storage_account_name = var.azure_tfstate_account
    container_name       = var.azure_tfstate_container
    key                  = "app/azure.tfstate"
    use_azuread_auth     = true
  }

  # Used only while an output is missing from the Azure state: before the first
  # Azure apply, or before the Azure side has applied Step 3 or Step 4 (PR plans,
  # the laptop plan). The deploy applies Azure first, so it always gets real
  # values. The check "azure_wiring" below warns while a placeholder is in use.
  defaults = {
    api_url                   = ""
    tenant_id                 = "00000000-0000-0000-0000-000000000000"
    api_identity_principal_id = "00000000-0000-0000-0000-000000000000"
    aws_federation_audience   = "api://00000000-0000-0000-0000-000000000000"
    aws_api_role_arn          = ""
    aws_files_bucket          = ""
    receipt_callback_secret   = ""
  }
}

locals {
  account_id = data.aws_caller_identity.current.account_id
  azure      = data.terraform_remote_state.azure.outputs

  # The `iss` of the API's v1 Entra tokens. The trailing slash is part of it.
  entra_issuer_url = "https://sts.windows.net/${local.azure.tenant_id}/"

  # The Azure stack builds the same two names from var.aws_account_id and gives
  # them to the API (naming convention, not state: no dependency cycle).
  api_role_name = "cloudshop-app-api"
  api_role_arn  = "arn:aws:iam::${local.account_id}:role/${local.api_role_name}"
  files_bucket  = "cloudshop-app-files-${local.account_id}"

  placeholder_audience = "api://00000000-0000-0000-0000-000000000000"
}

# Warnings only (a check never blocks a plan or apply).
check "azure_wiring" {
  assert {
    condition     = local.azure.aws_federation_audience != local.placeholder_audience
    error_message = "The Azure state has no aws_federation_audience yet, so the placeholder audience is used. Expected until the Azure stack has applied Step 3; the deploy applies Azure first."
  }

  # "" = the Azure side hasn't applied Step 3 yet (the warning above covers that).
  assert {
    condition     = contains(["", local.api_role_arn], local.azure.aws_api_role_arn)
    error_message = "The Azure stack gives the API the role ${local.azure.aws_api_role_arn}, but this stack creates ${local.api_role_arn}."
  }

  assert {
    condition     = contains(["", local.files_bucket], local.azure.aws_files_bucket)
    error_message = "The Azure stack gives the API the bucket ${local.azure.aws_files_bucket}, but this stack creates ${local.files_bucket}."
  }

  # The value is the secret: never put it in this message.
  assert {
    condition     = local.azure.receipt_callback_secret != ""
    error_message = "The Azure state has no receipt_callback_secret yet, so the placeholder (empty) is used. Expected until the Azure stack has applied Step 4; the deploy applies Azure first."
  }
}
