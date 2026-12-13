# ---------------------------------------------------------------------------
# Cosmos DB for NoSQL: carts and orders. Keys are off: the API reaches it only
# with its managed identity and a Cosmos data-plane role.
# ---------------------------------------------------------------------------

# Cosmos DB and Key Vault names are global across Azure, so both get the same
# random suffix. Kept in the state, so the names never change.
resource "random_string" "suffix" {
  length  = 6
  upper   = false
  special = false
}

# Free tier: only ONE free-tier account per subscription, and free tier can
# only be set when the account is created, never added later.
# tflint-ignore: azurerm_resources_missing_prevent_destroy # Step 5 runs terraform destroy on everything.
resource "azurerm_cosmosdb_account" "main" {
  #checkov:skip=CKV_AZURE_99:Cost rule: no VNets or private endpoints, so public network access stays on. Keys are off; only Entra identities with a Cosmos role get in.
  #checkov:skip=CKV_AZURE_100:A customer-managed key needs a Key Vault key and purge protection; the data is a demo shop's carts and orders, and Microsoft-managed encryption is on.
  #checkov:skip=CKV_AZURE_140:Keys ARE off: local_authentication_enabled = false. checkov 3.4.14 only reads the deprecated local_authentication_disabled, which azurerm 4.x replaced.
  #checkov:skip=CKV_AZURE_101:Cost rule: no VNets or private endpoints, so public network access stays on. Keys are off; only Entra identities with a Cosmos role get in.
  name                = "cosmos-cloudshop-${random_string.suffix.result}"
  resource_group_name = data.azurerm_resource_group.app.name
  location            = data.azurerm_resource_group.app.location
  offer_type          = "Standard"
  kind                = "GlobalDocumentDB"
  tags                = local.tags

  free_tier_enabled = true

  # No account keys: Entra ID (RBAC) only. local_authentication_disabled is
  # deprecated in azurerm 4.x; this is its replacement.
  local_authentication_enabled       = false
  access_key_metadata_writes_enabled = false

  minimal_tls_version           = "Tls12"
  public_network_access_enabled = true # cost rule: no VNets

  # The free tier covers 1000 RU/s. The cap makes sure it can never bill more.
  capacity {
    total_throughput_limit = 1000
  }

  consistency_policy {
    consistency_level = "Session"
  }

  geo_location {
    location          = data.azurerm_resource_group.app.location
    failover_priority = 0
  }
}

# 400 RU/s shared by both containers (the minimum for shared throughput).
# tflint-ignore: azurerm_resources_missing_prevent_destroy # Step 5 runs terraform destroy on everything.
resource "azurerm_cosmosdb_sql_database" "cloudshop" {
  name                = "cloudshop"
  resource_group_name = data.azurerm_resource_group.app.name
  account_name        = azurerm_cosmosdb_account.main.name
  throughput          = 400
}

# Both containers are partitioned by the user (the token's oid), so every
# request reads one partition. Items expire after 90 days, like the bucket's
# lifecycle rule.
# tflint-ignore: azurerm_resources_missing_prevent_destroy # Step 5 runs terraform destroy on everything.
resource "azurerm_cosmosdb_sql_container" "carts" {
  name                  = "carts"
  resource_group_name   = data.azurerm_resource_group.app.name
  account_name          = azurerm_cosmosdb_account.main.name
  database_name         = azurerm_cosmosdb_sql_database.cloudshop.name
  partition_key_paths   = ["/userId"]
  partition_key_version = 2
  default_ttl           = 7776000 # 90 days, in seconds
}

# tflint-ignore: azurerm_resources_missing_prevent_destroy # Step 5 runs terraform destroy on everything.
resource "azurerm_cosmosdb_sql_container" "orders" {
  name                  = "orders"
  resource_group_name   = data.azurerm_resource_group.app.name
  account_name          = azurerm_cosmosdb_account.main.name
  database_name         = azurerm_cosmosdb_sql_database.cloudshop.name
  partition_key_paths   = ["/userId"]
  partition_key_version = 2
  default_ttl           = 7776000 # 90 days, in seconds
}

# Cosmos data-plane roles. These are Cosmos's own RBAC, not Azure's: the role
# IDs are the two built-in ones, and the names must be GUIDs (fixed ones here,
# so they never change between plans).

# The API reads and writes items in the cloudshop database. It can't create or
# delete databases or containers: Terraform creates those.
resource "azurerm_cosmosdb_sql_role_assignment" "api" {
  name                = uuidv5("url", "cloudshop:cosmos:api-data-contributor")
  resource_group_name = data.azurerm_resource_group.app.name
  account_name        = azurerm_cosmosdb_account.main.name
  role_definition_id  = "${azurerm_cosmosdb_account.main.id}/sqlRoleDefinitions/00000000-0000-0000-0000-000000000002" # Built-in Data Contributor
  scope               = "${azurerm_cosmosdb_account.main.id}/dbs/${azurerm_cosmosdb_sql_database.cloudshop.name}"
  principal_id        = azurerm_user_assigned_identity.api.principal_id
}

# Ozan, read-only: Data Explorer in the portal.
resource "azurerm_cosmosdb_sql_role_assignment" "owner" {
  name                = uuidv5("url", "cloudshop:cosmos:owner-data-reader")
  resource_group_name = data.azurerm_resource_group.app.name
  account_name        = azurerm_cosmosdb_account.main.name
  role_definition_id  = "${azurerm_cosmosdb_account.main.id}/sqlRoleDefinitions/00000000-0000-0000-0000-000000000001" # Built-in Data Reader
  scope               = azurerm_cosmosdb_account.main.id
  principal_id        = var.owner_principal_id
}
