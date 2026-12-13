variable "resource_group_name" {
  description = "Existing app resource group, created by the bootstrap (GitHub variable AZURE_APP_RESOURCE_GROUP)."
  type        = string
  default     = "rg-cloudshop"
}

variable "api_image" {
  description = "Full API image reference, ghcr.io/haleshin/cloudshop-api:<commit SHA>."
  type        = string

  validation {
    condition     = startswith(var.api_image, "ghcr.io/")
    error_message = "api_image must be a GHCR image (ghcr.io/...)."
  }
}

variable "static_web_app_location" {
  description = "Static Web Apps has no Germany region; eastus2 is the closest one with the Free tier."
  type        = string
  default     = "eastus2"
}

variable "deploy_principal_id" {
  description = "Object ID of id-cloudshop-gh-deploy (GitHub variable AZURE_GH_DEPLOY_PRINCIPAL). It owns the Entra app and its service principal: with Application.ReadWrite.OwnedBy it can only manage what it owns."
  type        = string

  validation {
    condition     = can(regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$", var.deploy_principal_id))
    error_message = "deploy_principal_id must be a GUID (an object ID)."
  }
}

variable "aws_account_id" {
  description = "AWS account ID (GitHub variable AWS_ACCOUNT_ID). Builds the role ARN and bucket name that infra/aws creates."
  type        = string

  validation {
    condition     = can(regex("^[0-9]{12}$", var.aws_account_id))
    error_message = "aws_account_id must be exactly 12 digits."
  }
}

variable "plan_principal_id" {
  description = "Object ID of id-cloudshop-gh-plan (GitHub variable AZURE_GH_PLAN_PRINCIPAL). Gets Key Vault Secrets User, because pull-request plans refresh the receipt-callback secret."
  type        = string

  validation {
    condition     = can(regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$", var.plan_principal_id))
    error_message = "plan_principal_id must be a GUID (an object ID)."
  }
}

variable "owner_principal_id" {
  description = "Object ID of Ozan's user (GitHub variable AZURE_OWNER_PRINCIPAL). Read-only in the portal: Cosmos Data Reader and Key Vault Reader."
  type        = string

  validation {
    condition     = can(regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$", var.owner_principal_id))
    error_message = "owner_principal_id must be a GUID (an object ID)."
  }
}
