# ---------------------------------------------------------------------------
# GitHub Actions -> Azure without stored secrets (Week 12, OIDC).
#
# Two user-assigned managed identities, each trusting exactly one kind of
# GitHub token:
#   plan   : pull_request jobs              -> read-only, used for terraform plan
#   deploy : jobs in the "prod" environment -> can change the app resource group
# ---------------------------------------------------------------------------

locals {
  github_issuer   = "https://token.actions.githubusercontent.com"
  github_audience = ["api://AzureADTokenExchange"]

  # GitHub's OIDC subject: repositories created after 15 July 2026 use the
  # immutable format repo:OWNER@OWNER_ID/REPO@REPO_ID:..., older ones repo:OWNER/REPO:...
  github_repo_path = (
    var.github_owner_id == null
    ? "${var.github_owner}/${var.github_repo}"
    : "${var.github_owner}@${var.github_owner_id}/${var.github_repo}@${var.github_repo_id}"
  )
  github_subject_pr  = "repo:${local.github_repo_path}:pull_request"
  github_subject_env = "repo:${local.github_repo_path}:environment:${var.github_environment}"
}

resource "azurerm_user_assigned_identity" "gh_plan" {
  name                = "id-${var.name}-gh-plan"
  resource_group_name = azurerm_resource_group.mgmt.name
  location            = azurerm_resource_group.mgmt.location
  tags                = local.tags
}

resource "azurerm_user_assigned_identity" "gh_deploy" {
  name                = "id-${var.name}-gh-deploy"
  resource_group_name = azurerm_resource_group.mgmt.name
  location            = azurerm_resource_group.mgmt.location
  tags                = local.tags
}

resource "azurerm_federated_identity_credential" "gh_plan_pull_request" {
  name                      = "github-pull-request"
  user_assigned_identity_id = azurerm_user_assigned_identity.gh_plan.id
  issuer                    = local.github_issuer
  audience                  = local.github_audience
  subject                   = local.github_subject_pr
}

resource "azurerm_federated_identity_credential" "gh_deploy_environment" {
  name                      = "github-environment-${var.github_environment}"
  user_assigned_identity_id = azurerm_user_assigned_identity.gh_deploy.id
  issuer                    = local.github_issuer
  audience                  = local.github_audience
  subject                   = local.github_subject_env
}

# ---------------------------------------------------------------------------
# Plan identity: read-only, plus the few "list keys" calls the azurerm provider
# makes while refreshing state (it cannot plan without them). It still cannot
# create, change or delete anything.
# If a pull-request plan ever fails with AuthorizationFailed naming an action,
# add that action here and re-apply the bootstrap.
# ---------------------------------------------------------------------------
resource "azurerm_role_definition" "terraform_plan" {
  name        = "${var.name}-terraform-plan"
  scope       = azurerm_resource_group.app.id
  description = "Read-only access for terraform plan in pull requests, including the list-keys reads the azurerm provider needs to refresh state."

  permissions {
    actions = [
      "*/read",
      "Microsoft.App/containerApps/listSecrets/action",
      "Microsoft.DocumentDB/databaseAccounts/listConnectionStrings/action",
      "Microsoft.DocumentDB/databaseAccounts/listKeys/action",
      "Microsoft.DocumentDB/databaseAccounts/readonlykeys/action",
      "Microsoft.OperationalInsights/workspaces/sharedKeys/action",
      "Microsoft.Web/staticSites/listAppSettings/action",
      "Microsoft.Web/staticSites/listSecrets/action",
    ]
    not_actions = []
  }

  assignable_scopes = [azurerm_resource_group.app.id]
}

resource "azurerm_role_assignment" "gh_plan_app_rg" {
  scope              = azurerm_resource_group.app.id
  role_definition_id = azurerm_role_definition.terraform_plan.role_definition_resource_id
  principal_id       = azurerm_user_assigned_identity.gh_plan.principal_id
  principal_type     = "ServicePrincipal"
}

# The azurerm backend locks state with a blob lease, which is a write, so even
# the plan identity needs data-plane write access to the state container.
resource "azurerm_role_assignment" "gh_plan_tfstate" {
  scope                = azurerm_storage_account.tfstate.id
  role_definition_name = "Storage Blob Data Contributor"
  principal_id         = azurerm_user_assigned_identity.gh_plan.principal_id
  principal_type       = "ServicePrincipal"
}

# ---------------------------------------------------------------------------
# Deploy identity: full control of the app resource group only.
# RBAC Administrator lets the Azure stack grant the Container App its own
# narrow roles (Key Vault secrets, Cosmos data).
# ---------------------------------------------------------------------------
resource "azurerm_role_assignment" "gh_deploy_contributor" {
  scope                = azurerm_resource_group.app.id
  role_definition_name = "Contributor"
  principal_id         = azurerm_user_assigned_identity.gh_deploy.principal_id
  principal_type       = "ServicePrincipal"
}

resource "azurerm_role_assignment" "gh_deploy_rbac_admin" {
  scope                = azurerm_resource_group.app.id
  role_definition_name = "Role Based Access Control Administrator"
  principal_id         = azurerm_user_assigned_identity.gh_deploy.principal_id
  principal_type       = "ServicePrincipal"
}

resource "azurerm_role_assignment" "gh_deploy_tfstate" {
  scope                = azurerm_storage_account.tfstate.id
  role_definition_name = "Storage Blob Data Contributor"
  principal_id         = azurerm_user_assigned_identity.gh_deploy.principal_id
  principal_type       = "ServicePrincipal"
}

# ---------------------------------------------------------------------------
# Microsoft Graph permissions, so the pipeline can manage the Entra app
# registrations of the Azure stack (sign-in app, API app, AWS federation app).
#   deploy: Application.ReadWrite.OwnedBy -> only apps it created itself
#   plan  : Application.Read.All          -> read them during plan
# Granting these needs a Global Administrator or Privileged Role Administrator:
# that is you, as the owner of your own Azure account's directory.
# ---------------------------------------------------------------------------
data "azuread_service_principal" "msgraph" {
  client_id = "00000003-0000-0000-c000-000000000000" # Microsoft Graph
}

resource "azuread_app_role_assignment" "gh_deploy_graph" {
  app_role_id         = data.azuread_service_principal.msgraph.app_role_ids["Application.ReadWrite.OwnedBy"]
  principal_object_id = azurerm_user_assigned_identity.gh_deploy.principal_id
  resource_object_id  = data.azuread_service_principal.msgraph.object_id
}

resource "azuread_app_role_assignment" "gh_plan_graph" {
  app_role_id         = data.azuread_service_principal.msgraph.app_role_ids["Application.Read.All"]
  principal_object_id = azurerm_user_assigned_identity.gh_plan.principal_id
  resource_object_id  = data.azuread_service_principal.msgraph.object_id
}
