# Outputs of the Azure stack (applied first). The AWS stack reads them straight
# from the Azure state blob, signing in to Azure with Entra ID: CI sets
# ARM_USE_OIDC=true and ARM_CLIENT_ID/TENANT_ID/SUBSCRIPTION_ID; on the laptop the
# Azure CLI login is used. Same as the infra/azure backend block.
data "terraform_remote_state" "azure" {
  backend = "azurerm"

  config = {
    storage_account_name = var.azure_tfstate_account
    container_name       = var.azure_tfstate_container
    key                  = "app/azure.tfstate"
    use_azuread_auth     = true
  }

  # Before the first Azure apply the state has no outputs yet (PR plans);
  # the Lambda then gets an empty API_BASE_URL until the next deploy.
  defaults = {
    api_url = ""
  }
}
