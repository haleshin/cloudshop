output "api_url" {
  description = "Public HTTPS URL of the API. Read by the AWS stack and written into the SPA's config.json."
  value       = "https://${azurerm_container_app.api.ingress[0].fqdn}"
}

output "static_web_app_name" {
  description = "Used by the deploy job to fetch the deploy token at run time."
  value       = azurerm_static_web_app.web.name
}

output "static_web_app_url" {
  value = "https://${azurerm_static_web_app.web.default_host_name}"
}

output "tenant_id" {
  value = data.azurerm_client_config.current.tenant_id
}

output "api_identity_client_id" {
  description = "Client ID of id-cloudshop-api (Step 3: Entra federation to AWS)."
  value       = azurerm_user_assigned_identity.api.client_id
}

output "api_identity_principal_id" {
  description = "Object ID of id-cloudshop-api (Step 3: role assignments)."
  value       = azurerm_user_assigned_identity.api.principal_id
}

# The Static Web App's api_key (deploy token) is never an output: the deploy job
# fetches it at run time with az staticwebapp secrets list.
