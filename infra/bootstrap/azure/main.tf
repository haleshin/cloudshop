data "azurerm_client_config" "current" {}

locals {
  tags = {
    project     = var.name
    environment = "prod"
    owner       = var.owner
    course      = "cse415"
    managed-by  = "terraform-bootstrap"
  }
}

resource "random_string" "suffix" {
  length  = 6
  upper   = false
  special = false
}

# Holds the Terraform state and the CI identities. Never touched by the pipeline's apply.
resource "azurerm_resource_group" "mgmt" {
  name     = "rg-${var.name}-mgmt"
  location = var.location
  tags     = local.tags
}

# Empty on purpose: the Azure stack (infra/azure) creates everything inside it.
# Created here so the deploy identity can be limited to this one resource group.
resource "azurerm_resource_group" "app" {
  name     = "rg-${var.name}"
  location = var.location
  tags     = local.tags
}

# ---------------------------------------------------------------------------
# Remote state storage for infra/azure (Week 10: private, encrypted, versioned,
# locked). Encryption at rest is always on in Azure Storage; locking uses blob
# leases, so no extra resource is needed.
# ---------------------------------------------------------------------------
resource "azurerm_storage_account" "tfstate" {
  name                            = "st${var.name}tf${random_string.suffix.result}"
  resource_group_name             = azurerm_resource_group.mgmt.name
  location                        = azurerm_resource_group.mgmt.location
  account_kind                    = "StorageV2"
  account_tier                    = "Standard"
  account_replication_type        = "LRS"
  min_tls_version                 = "TLS1_2"
  allow_nested_items_to_be_public = false

  blob_properties {
    versioning_enabled = true

    delete_retention_policy {
      days = 14
    }

    container_delete_retention_policy {
      days = 14
    }
  }

  tags = local.tags
}

resource "azurerm_storage_container" "tfstate" {
  name                  = "tfstate"
  storage_account_id    = azurerm_storage_account.tfstate.id # Resource Manager API, no data-plane rights needed
  container_access_type = "private"
}

# You (the person running the bootstrap) also read and write state from the laptop
# with Entra ID auth (use_azuread_auth = true), so give yourself data access too.
resource "azurerm_role_assignment" "me_tfstate" {
  scope                = azurerm_storage_account.tfstate.id
  role_definition_name = "Storage Blob Data Contributor"
  principal_id         = data.azurerm_client_config.current.object_id
}
