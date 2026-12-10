variable "subscription_id" {
  description = "Azure subscription ID (az account show --query id -o tsv)."
  type        = string
}

variable "name" {
  description = "Short project name used in every resource name."
  type        = string
  default     = "cloudshop"

  validation {
    # The state storage account name is st<name>tf<6 random chars> and must be <= 24 lowercase alphanumerics.
    condition     = can(regex("^[a-z][a-z0-9]{2,13}$", var.name))
    error_message = "name must be 3-14 characters, lowercase letters and digits, starting with a letter."
  }
}

variable "location" {
  description = "Azure region. Germany West Central (Frankfurt) sits next to AWS eu-central-1; West Europe refuses new customers."
  type        = string
  default     = "germanywestcentral"
}

variable "owner" {
  description = "Value of the owner tag (Week 7 tagging strategy)."
  type        = string
}

variable "github_owner" {
  description = "GitHub user or organization that owns the repository. Case-sensitive, exactly as in the repo URL."
  type        = string
}

variable "github_repo" {
  description = "GitHub repository name. Case-sensitive, exactly as in the repo URL."
  type        = string
}

variable "github_environment" {
  description = "GitHub environment that gates deployments (required reviewer)."
  type        = string
  default     = "prod"
}
