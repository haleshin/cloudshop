# ---------------------------------------------------------------------------
# cloudshop-aws-federation: the Entra app that AWS trusts.
#
# This app is only an audience. Nothing signs in to it, it has no secret, no
# redirect URI and no permissions. The API's managed identity asks Entra for a
# token "for" this app (scope api://<client ID>/.default), and AWS STS accepts
# exactly that audience. A token for it is useless anywhere but AWS STS.
# ---------------------------------------------------------------------------
resource "azuread_application" "aws_federation" {
  display_name     = "cloudshop-aws-federation"
  sign_in_audience = "AzureADMyOrg" # this tenant only

  # The deploy identity has Application.ReadWrite.OwnedBy: it can only manage
  # apps it owns, so it must be an owner of what it creates.
  owners = [var.deploy_principal_id]
  notes  = local.entra_notes

  api {
    # v1 tokens: issuer https://sts.windows.net/<tenant>/, which is what the AWS
    # OIDC provider trusts. v2 tokens have another issuer and STS would refuse
    # every one. 1 is also the default; written out so it can't change unnoticed.
    requested_access_token_version = 1
  }

  # The identifier URI contains this app's own client ID, so it is set by the
  # separate azuread_application_identifier_uri below. Without this, every plan
  # would try to remove it again.
  lifecycle {
    ignore_changes = [identifier_uris]
  }
}

# Managed-identity tokens can only be issued for an app that has a service
# principal in the tenant.
resource "azuread_service_principal" "aws_federation" {
  client_id = azuread_application.aws_federation.client_id
  owners    = [var.deploy_principal_id]
  notes     = local.entra_notes

  # No app roles: AWS decides who may assume the role by the token's `sub`
  # (the API identity's object ID), not Entra.
  app_role_assignment_required = false
}

resource "azuread_application_identifier_uri" "aws_federation" {
  application_id = azuread_application.aws_federation.id
  identifier_uri = "api://${azuread_application.aws_federation.client_id}"

  # Set the URI only after the service principal exists: a first apply can
  # fail without this ordering.
  depends_on = [azuread_service_principal.aws_federation]
}
