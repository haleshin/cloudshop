# ---------------------------------------------------------------------------
# Logs: Container Apps -> Azure Monitor -> diagnostic setting -> Log Analytics.
# The environment is NOT linked to the workspace directly: on every refresh the
# direct link lists workspaces across the whole subscription, which the GitHub
# identities cannot do, so every plan would show a change that never goes away.
# ---------------------------------------------------------------------------
resource "azurerm_log_analytics_workspace" "logs" {
  name                = "log-cloudshop"
  resource_group_name = data.azurerm_resource_group.app.name
  location            = data.azurerm_resource_group.app.location
  sku                 = "PerGB2018"
  retention_in_days   = 30
  daily_quota_gb      = 0.1 # cost cap: ingestion stops for the day after 100 MB
  tags                = local.tags
}

resource "azurerm_container_app_environment" "env" {
  name                = "cae-cloudshop"
  resource_group_name = data.azurerm_resource_group.app.name
  location            = data.azurerm_resource_group.app.location
  logs_destination    = "azure-monitor"
  tags                = local.tags

  # Azure creates every new environment with this built-in serverless profile
  # (pay per use, scales to zero). Declared here so Terraform stops trying to
  # remove it. No dedicated (paid) profiles.
  workload_profile {
    name                  = "Consumption"
    workload_profile_type = "Consumption"
  }
}

# No log_analytics_destination_type: Azure does not store it for this resource
# type, so it never settles. The logs still go to the resource-specific tables
# ContainerAppConsoleLogs / ContainerAppSystemLogs (not AzureDiagnostics).
resource "azurerm_monitor_diagnostic_setting" "env" {
  name                       = "diag-cae-cloudshop"
  target_resource_id         = azurerm_container_app_environment.env.id
  log_analytics_workspace_id = azurerm_log_analytics_workspace.logs.id

  enabled_log {
    category = "ContainerAppConsoleLogs"
  }

  enabled_log {
    category = "ContainerAppSystemLogs"
  }
}

# ---------------------------------------------------------------------------
# The API. Its own identity is its only credential, with no stored keys:
#   - AWS: it gets Entra tokens for cloudshop-aws-federation and swaps them for
#     AWS credentials (aws-federation.tf);
#   - Cosmos DB: the data-plane role Data Contributor (cosmos.tf);
#   - Key Vault: Secrets User, for the receipt-callback secret (keyvault.tf).
# ---------------------------------------------------------------------------
resource "azurerm_user_assigned_identity" "api" {
  name                = "id-cloudshop-api"
  resource_group_name = data.azurerm_resource_group.app.name
  location            = data.azurerm_resource_group.app.location
  tags                = local.tags
}

resource "azurerm_container_app" "api" {
  name                         = "ca-cloudshop-api"
  resource_group_name          = data.azurerm_resource_group.app.name
  container_app_environment_id = azurerm_container_app_environment.env.id
  revision_mode                = "Single"
  workload_profile_name        = "Consumption" # the serverless profile above
  tags                         = local.tags

  identity {
    type         = "UserAssigned"
    identity_ids = [azurerm_user_assigned_identity.api.id]
  }

  # A Key Vault reference: Container Apps reads the value with the API's
  # identity. The versionless ID means it follows the latest version.
  secret {
    name                = "receipt-callback-secret"
    key_vault_secret_id = azurerm_key_vault_secret.receipt_callback.versionless_id
    identity            = azurerm_user_assigned_identity.api.id
  }

  template {
    min_replicas = 0 # scale to zero: no cost while idle
    max_replicas = 1

    container {
      name  = "api"
      image = var.api_image

      # Spring Security + the Cosmos SDK (with Netty) need more than 0.25 vCPU /
      # 0.5 GiB. 0.5 / 1Gi is a valid Consumption pair, still in the free grant
      # with scale to zero. The Dockerfile's MaxRAMPercentage=75 gives a heap
      # of about 768 MB.
      cpu    = 0.5
      memory = "1Gi"

      env {
        name  = "APP_CORS_ALLOWED_ORIGINS"
        value = "https://${azurerm_static_web_app.web.default_host_name}"
      }

      # Federation to AWS. None of these is a secret: the API gets a token for
      # the audience from its own identity and swaps it for AWS credentials.
      # The names never start with AWS_: AWS_ROLE_ARN would switch on the AWS
      # SDK's own web-identity provider, which expects a token file.
      env {
        name  = "AZURE_CLIENT_ID" # which managed identity to ask for tokens
        value = azurerm_user_assigned_identity.api.client_id
      }

      env {
        name  = "APP_AWS_ROLE_ARN"
        value = local.aws_api_role_arn
      }

      env {
        name  = "APP_AWS_BUCKET"
        value = local.aws_files_bucket
      }

      env {
        name  = "APP_AWS_TOKEN_AUDIENCE"
        value = azuread_application_identifier_uri.aws_federation.identifier_uri
      }

      # Sign-in: the API accepts v2 access tokens from this tenant whose
      # audience is cloudshop-api's client ID (entra.tf).
      env {
        name  = "APP_ENTRA_TENANT_ID"
        value = data.azurerm_client_config.current.tenant_id
      }

      env {
        name  = "APP_ENTRA_API_CLIENT_ID"
        value = azuread_application.api.client_id
      }

      # Carts and orders. No key: the identity's Cosmos role (cosmos.tf).
      env {
        name  = "APP_COSMOS_ENDPOINT"
        value = azurerm_cosmosdb_account.main.endpoint
      }

      # Checks the receipt Lambda's signed callback. From the Key Vault
      # reference above, never a plain value.
      env {
        name        = "APP_RECEIPT_CALLBACK_SECRET"
        secret_name = "receipt-callback-secret"
      }

      # A cold JVM at 0.5 vCPU is slow: allow up to 2 minutes (24 x 5 s) to start.
      startup_probe {
        transport               = "HTTP"
        port                    = 8080
        path                    = "/health"
        interval_seconds        = 5
        failure_count_threshold = 24
      }

      liveness_probe {
        transport = "HTTP"
        port      = 8080
        path      = "/health"
      }

      readiness_probe {
        transport = "HTTP"
        port      = 8080
        path      = "/health"
      }
    }
  }

  ingress {
    external_enabled           = true
    target_port                = 8080
    allow_insecure_connections = false

    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }

  # The Key Vault reference is checked when the app is saved: wait until the
  # identity's new Key Vault role works (keyvault.tf).
  depends_on = [time_sleep.kv_rbac]
}
