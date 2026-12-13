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
# The API. Its own identity gets Entra tokens for cloudshop-aws-federation and
# swaps them for AWS credentials (see aws-federation.tf): no stored keys.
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

  template {
    min_replicas = 0 # scale to zero: no cost while idle
    max_replicas = 1

    container {
      name   = "api"
      image  = var.api_image
      cpu    = 0.25
      memory = "0.5Gi"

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

      env {
        name  = "APP_PROBE_ENABLED"
        value = "true" # Step 3 only; Step 4 removes the probe
      }

      # A cold JVM at 0.25 vCPU is slow: allow up to 2 minutes (24 x 5 s) to start.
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
}
