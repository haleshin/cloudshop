terraform {
  required_version = ">= 1.11"

  required_providers {
    # 4.x on purpose: AzureRM 5.0 changed several schemas.
    azurerm = {
      source  = "hashicorp/azurerm"
      version = "~> 4.0"
    }
    # Entra ID objects (Step 3: the app AWS trusts).
    azuread = {
      source  = "hashicorp/azuread"
      version = "~> 3.0"
    }
    # Step 4: the global-name suffix, the scope ID and the receipt-callback secret.
    random = {
      source  = "hashicorp/random"
      version = "~> 3.9"
    }
    # Step 4: the wait for new Key Vault roles to take effect (keyvault.tf).
    time = {
      source  = "hashicorp/time"
      version = "~> 0.14"
    }
  }

  # storage_account_name and container_name come from -backend-config.
  # No resource_group_name: with Entra ID auth the backend only needs the blob
  # data plane, and the GitHub identities have no rights on rg-cloudshop-mgmt.
  # Sign-in: CI sets ARM_USE_OIDC=true; on the laptop the Azure CLI login is used.
  backend "azurerm" {
    key              = "app/azure.tfstate"
    use_azuread_auth = true
  }
}

provider "azurerm" {
  features {
    # Purging a deleted vault (or secret) needs deletedVaults/purge at
    # subscription scope, which the deploy identity doesn't have. So Step 5's
    # destroy only soft-deletes the vault; Azure removes it after 7 days
    # (soft_delete_retention_days in keyvault.tf).
    key_vault {
      purge_soft_delete_on_destroy          = false
      purge_soft_deleted_secrets_on_destroy = false
    }
  }

  # The subscription comes from ARM_SUBSCRIPTION_ID. Resource providers were
  # registered once by the bootstrap; the deploy identity cannot register them.
  resource_provider_registrations = "none"
}

# Signs in from the same ARM_* environment variables as azurerm: ARM_TENANT_ID
# and ARM_CLIENT_ID with ARM_USE_OIDC=true in CI, the Azure CLI on the laptop.
provider "azuread" {}
