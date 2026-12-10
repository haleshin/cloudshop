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
