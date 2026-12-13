# ---------------------------------------------------------------------------
# Sign-in (Step 4). Who signs in where:
#
#   - The browser signs the user in to cloudshop-web: a single-page app, so it
#     has no secret and uses PKCE. It asks Entra for an access token for
#     cloudshop-api's scope access_as_user.
#   - The API never signs anyone in. It only validates those tokens: issuer =
#     this tenant, audience = cloudshop-api's client ID, scope access_as_user.
#     The token's `oid` is the user ID for carts and orders.
#
# Why v2 tokens here, while cloudshop-aws-federation (aws-federation.tf) stays
# on v1: v2 tokens have issuer https://login.microsoftonline.com/<tenant>/v2.0
# and `aud` = the client ID, which is what the API checks. AWS STS trusts the
# v1 issuer https://sts.windows.net/<tenant>/, so the federation app keeps v1.
#
# The deploy identity owns every app and service principal here, as in Step 3
# (Application.ReadWrite.OwnedBy only lets it manage what it owns).
# ---------------------------------------------------------------------------

# The scope's ID. Created once and kept in the state, so it never changes: the
# web app's permission and the pre-authorization both refer to it.
resource "random_uuid" "api_scope" {}

resource "azuread_application" "api" {
  display_name     = "cloudshop-api"
  sign_in_audience = "AzureADMyOrg" # this tenant only
  owners           = [var.deploy_principal_id]
  notes            = local.entra_notes

  api {
    requested_access_token_version = 2

    oauth2_permission_scope {
      id                         = random_uuid.api_scope.result
      value                      = "access_as_user"
      type                       = "User" # users can consent for themselves
      enabled                    = true
      admin_consent_display_name = "Use Cloudshop as the signed-in user"
      admin_consent_description  = "Lets the Cloudshop web app call the Cloudshop API as the signed-in user: their cart, orders and receipts."
      user_consent_display_name  = "Use Cloudshop as you"
      user_consent_description   = "Lets the Cloudshop web app call the Cloudshop API as you: your cart, orders and receipts."
    }
  }

  # The identifier URI contains this app's own client ID, so it is set by the
  # separate azuread_application_identifier_uri below (as in aws-federation.tf).
  lifecycle {
    ignore_changes = [identifier_uris]
  }
}

resource "azuread_service_principal" "api" {
  client_id = azuread_application.api.client_id
  owners    = [var.deploy_principal_id]
  notes     = local.entra_notes
}

resource "azuread_application_identifier_uri" "api" {
  application_id = azuread_application.api.id
  identifier_uri = "api://${azuread_application.api.client_id}"

  # Set the URI only after the service principal exists: a first apply can
  # fail without this ordering.
  depends_on = [azuread_service_principal.api]
}

resource "azuread_application" "web" {
  display_name     = "cloudshop-web"
  sign_in_audience = "AzureADMyOrg"
  owners           = [var.deploy_principal_id]
  notes            = local.entra_notes

  # /redirect is MSAL's redirect bridge (frontend main.ts). The bare origins
  # end in "/" because Entra refuses a URI with no path otherwise.
  single_page_application {
    redirect_uris = [
      "https://${azurerm_static_web_app.web.default_host_name}/redirect",
      "https://${azurerm_static_web_app.web.default_host_name}/",
      "http://localhost:4200/redirect",
      "http://localhost:4200/",
    ]
  }

  # The web app asks for exactly one permission: the API's scope.
  required_resource_access {
    resource_app_id = azuread_application.api.client_id

    resource_access {
      id   = random_uuid.api_scope.result
      type = "Scope"
    }
  }
}

resource "azuread_service_principal" "web" {
  client_id = azuread_application.web.client_id
  owners    = [var.deploy_principal_id]
  notes     = local.entra_notes
}

# The API trusts the web app for its scope, so users never see a consent
# prompt for it. No admin-consent grant is needed (the deploy identity couldn't
# make one anyway).
resource "azuread_application_pre_authorized" "web" {
  application_id       = azuread_application.api.id
  authorized_client_id = azuread_application.web.client_id
  permission_ids       = [random_uuid.api_scope.result]
}
