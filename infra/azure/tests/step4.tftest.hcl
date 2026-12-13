# Step 4 unit tests for the Azure stack. Offline: every provider is mocked, so
# nothing signs in and nothing is created (the 180 s time_sleep doesn't wait).
#
#   cd infra/azure && terraform init -backend=false && terraform test
#
# command = apply: under plan, mocked computed values (client IDs, resource IDs)
# stay unknown and asserts on them fail. With mocks, apply is still offline.

mock_provider "azurerm" {
  mock_data "azurerm_client_config" {
    defaults = {
      tenant_id       = "11111111-1111-1111-1111-111111111111"
      client_id       = "22222222-2222-2222-2222-222222222222"
      object_id       = "33333333-3333-3333-3333-333333333333"
      subscription_id = "44444444-4444-4444-4444-444444444444"
    }
  }

  mock_data "azurerm_resource_group" {
    defaults = {
      id       = "/subscriptions/44444444-4444-4444-4444-444444444444/resourceGroups/rg-cloudshop"
      name     = "rg-cloudshop"
      location = "germanywestcentral"
    }
  }

  mock_resource "azurerm_static_web_app" {
    defaults = {
      default_host_name = "swa-test.azurestaticapps.net"
    }
  }

  mock_resource "azurerm_cosmosdb_account" {
    defaults = {
      id       = "/subscriptions/44444444-4444-4444-4444-444444444444/resourceGroups/rg-cloudshop/providers/Microsoft.DocumentDB/databaseAccounts/cosmos-cloudshop-abc123"
      endpoint = "https://cosmos-cloudshop-abc123.documents.azure.com:443/"
    }
  }

  # IDs that other resources take as arguments must look like real Azure IDs:
  # the provider still validates arguments when it is mocked.
  mock_resource "azurerm_key_vault" {
    defaults = {
      id = "/subscriptions/44444444-4444-4444-4444-444444444444/resourceGroups/rg-cloudshop/providers/Microsoft.KeyVault/vaults/kv-cloudshop-abc123"
    }
  }

  mock_resource "azurerm_user_assigned_identity" {
    defaults = {
      id           = "/subscriptions/44444444-4444-4444-4444-444444444444/resourceGroups/rg-cloudshop/providers/Microsoft.ManagedIdentity/userAssignedIdentities/id-cloudshop-api"
      principal_id = "88888888-8888-8888-8888-888888888888"
      client_id    = "99999999-9999-9999-9999-999999999999"
    }
  }

  mock_resource "azurerm_log_analytics_workspace" {
    defaults = {
      id = "/subscriptions/44444444-4444-4444-4444-444444444444/resourceGroups/rg-cloudshop/providers/Microsoft.OperationalInsights/workspaces/log-cloudshop"
    }
  }

  mock_resource "azurerm_container_app_environment" {
    defaults = {
      id = "/subscriptions/44444444-4444-4444-4444-444444444444/resourceGroups/rg-cloudshop/providers/Microsoft.App/managedEnvironments/cae-cloudshop"
    }
  }

  mock_resource "azurerm_key_vault_secret" {
    defaults = {
      versionless_id = "https://kv-cloudshop-abc123.vault.azure.net/secrets/receipt-callback-secret"
    }
  }
}

# Every mocked app gets the same IDs. That is fine here: the asserts check
# which attribute feeds which, and the provider only checks the GUID format.
mock_provider "azuread" {
  mock_resource "azuread_application" {
    defaults = {
      id        = "/applications/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
      client_id = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
    }
  }
}

mock_provider "random" {
  mock_resource "random_uuid" {
    defaults = {
      result = "cccccccc-cccc-cccc-cccc-cccccccccccc"
    }
  }
}

mock_provider "time" {}

variables {
  api_image           = "ghcr.io/haleshin/cloudshop-api:test"
  deploy_principal_id = "55555555-5555-5555-5555-555555555555"
  plan_principal_id   = "66666666-6666-6666-6666-666666666666"
  owner_principal_id  = "77777777-7777-7777-7777-777777777777"
  aws_account_id      = "123456789012"
}

run "step4_azure" {
  command = apply

  # --- Entra --------------------------------------------------------------

  assert {
    condition     = one(azuread_application.api.api).requested_access_token_version == 2
    error_message = "cloudshop-api must issue v2 access tokens."
  }

  assert {
    condition     = one(one(azuread_application.api.api).oauth2_permission_scope).value == "access_as_user"
    error_message = "cloudshop-api must expose exactly the scope access_as_user."
  }

  assert {
    condition     = one(one(azuread_application.api.api).oauth2_permission_scope).id == random_uuid.api_scope.result
    error_message = "The scope's ID must come from random_uuid.api_scope."
  }

  assert {
    condition     = azuread_application_pre_authorized.web.permission_ids == toset([random_uuid.api_scope.result])
    error_message = "The pre-authorization must name the same scope ID."
  }

  assert {
    condition     = azuread_application_pre_authorized.web.authorized_client_id == azuread_application.web.client_id
    error_message = "The API must pre-authorize the web app's client ID."
  }

  assert {
    condition = one(azuread_application.web.single_page_application).redirect_uris == toset([
      "https://swa-test.azurestaticapps.net/redirect",
      "https://swa-test.azurestaticapps.net/",
      "http://localhost:4200/redirect",
      "http://localhost:4200/",
    ])
    error_message = "cloudshop-web must have exactly the four SPA redirect URIs."
  }

  assert {
    condition     = output.api_scope == "api://${azuread_application.api.client_id}/access_as_user"
    error_message = "api_scope must be api://<API client ID>/access_as_user."
  }

  # --- Cosmos DB ----------------------------------------------------------

  assert {
    condition     = azurerm_cosmosdb_account.main.local_authentication_enabled == false
    error_message = "Cosmos DB account keys must be off."
  }

  assert {
    condition     = azurerm_cosmosdb_account.main.free_tier_enabled && one(azurerm_cosmosdb_account.main.capacity).total_throughput_limit == 1000
    error_message = "Cosmos DB must be free tier, capped at 1000 RU/s."
  }

  assert {
    condition = alltrue([
      for c in [azurerm_cosmosdb_sql_container.carts, azurerm_cosmosdb_sql_container.orders] :
      c.partition_key_paths == tolist(["/userId"]) && c.default_ttl == 7776000
    ])
    error_message = "Both containers must be partitioned by /userId with a 90-day TTL."
  }

  assert {
    condition     = endswith(azurerm_cosmosdb_sql_role_assignment.api.role_definition_id, "/sqlRoleDefinitions/00000000-0000-0000-0000-000000000002") && endswith(azurerm_cosmosdb_sql_role_assignment.api.scope, "/dbs/cloudshop")
    error_message = "The API gets Data Contributor on the cloudshop database only."
  }

  assert {
    condition     = endswith(azurerm_cosmosdb_sql_role_assignment.owner.role_definition_id, "/sqlRoleDefinitions/00000000-0000-0000-0000-000000000001") && azurerm_cosmosdb_sql_role_assignment.owner.principal_id == var.owner_principal_id
    error_message = "The owner gets Data Reader, read-only."
  }

  # --- Key Vault ----------------------------------------------------------

  assert {
    condition     = azurerm_key_vault.main.rbac_authorization_enabled && azurerm_key_vault.main.soft_delete_retention_days == 7 && !azurerm_key_vault.main.purge_protection_enabled
    error_message = "The vault must use RBAC, 7-day soft delete and no purge protection."
  }

  assert {
    condition     = time_sleep.kv_rbac.create_duration == "180s"
    error_message = "The wait for the new Key Vault roles must be 180 s."
  }

  assert {
    condition = time_sleep.kv_rbac.triggers == tomap({
      kv_deploy = azurerm_role_assignment.kv_deploy.id
      kv_plan   = azurerm_role_assignment.kv_plan.id
      kv_api    = azurerm_role_assignment.kv_api.id
      kv_owner  = azurerm_role_assignment.kv_owner.id
    })
    error_message = "The wait must be triggered by all four Key Vault role assignments."
  }

  # --- Container App ------------------------------------------------------

  assert {
    condition     = one(one(azurerm_container_app.api.template).container).cpu == 0.5 && one(one(azurerm_container_app.api.template).container).memory == "1Gi"
    error_message = "The API needs 0.5 vCPU and 1Gi."
  }

  assert {
    condition     = !contains([for e in one(one(azurerm_container_app.api.template).container).env : e.name], "APP_PROBE_ENABLED")
    error_message = "The Step 3 probe flag must be gone."
  }

  assert {
    condition = alltrue([
      for n in ["APP_ENTRA_TENANT_ID", "APP_ENTRA_API_CLIENT_ID", "APP_COSMOS_ENDPOINT", "APP_RECEIPT_CALLBACK_SECRET"] :
      contains([for e in one(one(azurerm_container_app.api.template).container).env : e.name], n)
    ])
    error_message = "The API is missing one of the Step 4 env vars."
  }

  assert {
    condition = one([
      for e in one(one(azurerm_container_app.api.template).container).env : e.secret_name
      if e.name == "APP_RECEIPT_CALLBACK_SECRET"
    ]) == one(azurerm_container_app.api.secret).name
    error_message = "APP_RECEIPT_CALLBACK_SECRET must come from the app's secret, not a plain value."
  }

  assert {
    condition     = one(azurerm_container_app.api.secret).key_vault_secret_id == azurerm_key_vault_secret.receipt_callback.versionless_id && one(azurerm_container_app.api.secret).identity == azurerm_user_assigned_identity.api.id
    error_message = "The app's secret must be a Key Vault reference (versionless ID) read with the API's identity."
  }

  assert {
    condition     = one([for e in one(one(azurerm_container_app.api.template).container).env : e.value if e.name == "APP_CORS_ALLOWED_ORIGINS"]) == "https://swa-test.azurestaticapps.net"
    error_message = "CORS must allow exactly the Static Web App."
  }
}
