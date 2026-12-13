# ---------------------------------------------------------------------------
# The receipt-callback secret. The receipt Lambda (AWS) signs its callback to
# the API with it, and the API checks the signature (HMAC-SHA256).
#
# One value, made here, and stored in two places:
#   Azure: this Key Vault -> the Container App, through a Key Vault reference
#          (the app's identity reads it; the value is never in the app's config).
#   AWS:   infra/aws reads the sensitive output -> Secrets Manager -> the Lambda.
# ---------------------------------------------------------------------------

resource "random_password" "receipt_callback" {
  length  = 48
  special = false # letters and digits: no escaping trouble in any tool
}

# tflint-ignore: azurerm_resources_missing_prevent_destroy # Step 5 runs terraform destroy on everything.
resource "azurerm_key_vault" "main" {
  #checkov:skip=CKV_AZURE_42:Recovery is on: soft delete is always on (7 days). Purge protection is off on purpose: with it, Step 5's destroy couldn't remove the vault (see versions.tf).
  #checkov:skip=CKV_AZURE_110:Purge protection is off on purpose: Step 5 destroys everything, and the deploy identity has no purge rights (see versions.tf).
  #checkov:skip=CKV_AZURE_109:Cost rule: no VNets or private endpoints, so the firewall allows public access. RBAC mode: only identities with a Key Vault role read the secret.
  #checkov:skip=CKV_AZURE_189:Cost rule: no VNets or private endpoints, so public network access stays on. RBAC mode: only identities with a Key Vault role read the secret.
  #checkov:skip=CKV2_AZURE_32:Cost rule: no private endpoint (it needs a VNet).
  name                       = "kv-cloudshop-${random_string.suffix.result}"
  resource_group_name        = data.azurerm_resource_group.app.name
  location                   = data.azurerm_resource_group.app.location
  tenant_id                  = data.azurerm_client_config.current.tenant_id
  sku_name                   = "standard"
  rbac_authorization_enabled = true # Azure roles, no access policies
  soft_delete_retention_days = 7    # the minimum
  purge_protection_enabled   = false
  # Cost rule: no VNets or private endpoints.
  public_network_access_enabled = true
  tags                          = local.tags
}

# Who may do what with the vault's secrets.

# The deploy identity writes the secret.
resource "azurerm_role_assignment" "kv_deploy" {
  scope                = azurerm_key_vault.main.id
  role_definition_name = "Key Vault Secrets Officer"
  principal_id         = var.deploy_principal_id
  principal_type       = "ServicePrincipal"
}

# Pull-request plans refresh the secret, which reads its value. The plan
# identity can already read the state that holds it, so this exposes nothing new.
resource "azurerm_role_assignment" "kv_plan" {
  scope                = azurerm_key_vault.main.id
  role_definition_name = "Key Vault Secrets User"
  principal_id         = var.plan_principal_id
  principal_type       = "ServicePrincipal"
}

# The API's identity resolves the Container App's Key Vault reference.
resource "azurerm_role_assignment" "kv_api" {
  scope                = azurerm_key_vault.main.id
  role_definition_name = "Key Vault Secrets User"
  principal_id         = azurerm_user_assigned_identity.api.principal_id
  principal_type       = "ServicePrincipal"
}

# Ozan, in the portal: sees that the secret exists, never its value.
resource "azurerm_role_assignment" "kv_owner" {
  scope                = azurerm_key_vault.main.id
  role_definition_name = "Key Vault Reader"
  principal_id         = var.owner_principal_id
  principal_type       = "User"
}

# Container Apps checks a Key Vault reference when the app is saved, and a new
# role assignment can take minutes to take effect. This waits 3 minutes after
# the roles are created. It only waits on the first apply (or when a role is
# replaced); later applies don't wait.
resource "time_sleep" "kv_rbac" {
  create_duration = "180s"

  triggers = {
    kv_deploy = azurerm_role_assignment.kv_deploy.id
    kv_plan   = azurerm_role_assignment.kv_plan.id
    kv_api    = azurerm_role_assignment.kv_api.id
    kv_owner  = azurerm_role_assignment.kv_owner.id
  }

  depends_on = [
    azurerm_role_assignment.kv_deploy,
    azurerm_role_assignment.kv_plan,
    azurerm_role_assignment.kv_api,
    azurerm_role_assignment.kv_owner,
  ]
}

# The secret's refresh finds the vault from its URL. That works because the
# vault is always refreshed first (the secret depends on it).
# tflint-ignore: azurerm_resources_missing_prevent_destroy # Step 5 runs terraform destroy on everything.
resource "azurerm_key_vault_secret" "receipt_callback" {
  #checkov:skip=CKV_AZURE_41:No expiry date: the value is rotated by replacing random_password, and an expired secret would break the Container App's Key Vault reference.
  name         = "receipt-callback-secret"
  key_vault_id = azurerm_key_vault.main.id
  value        = random_password.receipt_callback.result
  content_type = "text/plain"

  depends_on = [time_sleep.kv_rbac]
}
