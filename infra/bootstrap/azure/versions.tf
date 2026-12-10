terraform {
  # 1.11+ is needed later for S3 native state locking (use_lockfile) in the AWS stack;
  # keep both bootstrap stacks on the same minimum.
  required_version = ">= 1.11.0"

  required_providers {
    # Pinned to the 4.x line on purpose: AzureRM 5.0 (July 2026) changed several schemas.
    azurerm = {
      source  = "hashicorp/azurerm"
      version = "~> 4.0"
    }
    azuread = {
      source  = "hashicorp/azuread"
      version = "~> 3.0"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.6"
    }
  }

  # No backend block: the bootstrap creates the state storage that every other
  # stack uses, so its own state stays on the laptop (gitignored). See
  # docs/step-1-foundation.md for why, and how to back it up.
}

provider "azurerm" {
  features {}
  subscription_id     = var.subscription_id
  storage_use_azuread = true # A4: reach storage with Entra ID, not the account key
  # Register only what this project uses (Microsoft's least-privilege advice)
  # instead of the provider's default list.
  resource_provider_registrations = "none"
  resource_providers_to_register = [
    "Microsoft.App",                 # Container Apps
    "Microsoft.DocumentDB",          # Cosmos DB
    "Microsoft.Insights",            # Application Insights, diagnostics
    "Microsoft.KeyVault",            # Key Vault
    "Microsoft.ManagedIdentity",     # user-assigned identities
    "Microsoft.OperationalInsights", # Log Analytics for Container Apps
    "Microsoft.Storage",             # Terraform state storage
    "Microsoft.Web",                 # Static Web Apps
  ]
}

provider "azuread" {}
