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
  features {}

  # The subscription comes from ARM_SUBSCRIPTION_ID. Resource providers were
  # registered once by the bootstrap; the deploy identity cannot register them.
  resource_provider_registrations = "none"
}

# Signs in from the same ARM_* environment variables as azurerm: ARM_TENANT_ID
# and ARM_CLIENT_ID with ARM_USE_OIDC=true in CI, the Azure CLI on the laptop.
provider "azuread" {}
