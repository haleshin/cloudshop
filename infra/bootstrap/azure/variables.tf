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

variable "github_owner_id" {
  description = "Numeric ID of the repository owner. Repositories created after 15 July 2026 put it in the OIDC subject (repo:OWNER@OWNER_ID/REPO@REPO_ID:...). gh api repos/OWNER/REPO --jq .owner.id. Leave null for older repositories that still use name-only subjects."
  type        = string
  default     = null
}

variable "github_repo_id" {
  description = "Numeric ID of the repository (gh api repos/OWNER/REPO --jq .id). Set together with github_owner_id."
  type        = string
  default     = null

  validation {
    condition     = (var.github_repo_id == null) == (var.github_owner_id == null)
    error_message = "Set both github_owner_id and github_repo_id, or neither."
  }
}

variable "github_environment" {
  description = "GitHub environment that gates deployments (required reviewer)."
  type        = string
  default     = "prod"
}
