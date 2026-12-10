output "tenant_id" {
  value = data.azurerm_client_config.current.tenant_id
}

output "subscription_id" {
  value = var.subscription_id
}

output "app_resource_group" {
  value = azurerm_resource_group.app.name
}

output "tfstate_resource_group" {
  value = azurerm_resource_group.mgmt.name
}

output "tfstate_storage_account" {
  value = azurerm_storage_account.tfstate.name
}

output "tfstate_container" {
  value = azurerm_storage_container.tfstate.name
}

output "gh_plan_principal_id" {
  description = "Object ID of the plan identity. The Azure stack grants it read access to Key Vault secrets."
  value       = azurerm_user_assigned_identity.gh_plan.principal_id
}

output "gh_deploy_principal_id" {
  value = azurerm_user_assigned_identity.gh_deploy.principal_id
}

# Copy these into GitHub: Settings -> Secrets and variables -> Actions -> Variables.
# They are identifiers, not secrets, so repository *variables* are the right place.
output "github_actions_variables" {
  value = {
    AZURE_TENANT_ID           = data.azurerm_client_config.current.tenant_id
    AZURE_SUBSCRIPTION_ID     = var.subscription_id
    AZURE_CLIENT_ID_PLAN      = azurerm_user_assigned_identity.gh_plan.client_id
    AZURE_CLIENT_ID_DEPLOY    = azurerm_user_assigned_identity.gh_deploy.client_id
    AZURE_APP_RESOURCE_GROUP  = azurerm_resource_group.app.name
    AZURE_TFSTATE_RG          = azurerm_resource_group.mgmt.name
    AZURE_TFSTATE_ACCOUNT     = azurerm_storage_account.tfstate.name
    AZURE_TFSTATE_CONTAINER   = azurerm_storage_container.tfstate.name
    AZURE_GH_PLAN_PRINCIPAL   = azurerm_user_assigned_identity.gh_plan.principal_id
    AZURE_GH_DEPLOY_PRINCIPAL = azurerm_user_assigned_identity.gh_deploy.principal_id
  }
}
