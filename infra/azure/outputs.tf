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
  description = "Client ID of id-cloudshop-api. The API gets it as AZURE_CLIENT_ID, to pick this identity when it asks for tokens."
  value       = azurerm_user_assigned_identity.api.client_id
}

output "api_identity_principal_id" {
  description = "Object ID of id-cloudshop-api: the `sub` of its tokens. Read by the AWS stack for the trust policy of cloudshop-app-api."
  value       = azurerm_user_assigned_identity.api.principal_id
}

output "aws_federation_audience" {
  description = "Identifier URI of cloudshop-aws-federation (api://<client ID>): the `aud` of the API's tokens. Read by the AWS stack for the OIDC provider and the trust policy."
  value       = azuread_application_identifier_uri.aws_federation.identifier_uri
}

output "aws_api_role_arn" {
  description = "The role the API assumes, by naming convention. The AWS stack's check block compares it with the role it creates."
  value       = local.aws_api_role_arn
}

output "aws_files_bucket" {
  description = "The bucket the API writes to, by naming convention. The AWS stack's check block compares it with the bucket it creates."
  value       = local.aws_files_bucket
}

# The Static Web App's api_key (deploy token) is never an output: the deploy job
# fetches it at run time with az staticwebapp secrets list.
