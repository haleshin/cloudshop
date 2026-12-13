# ---------------------------------------------------------------------------
# Federation: the API's managed identity (Azure) assumes cloudshop-app-api.
# The API gets an Entra token for the cloudshop-aws-federation app and swaps it
# at STS (AssumeRoleWithWebIdentity) for 1-hour AWS credentials. No AWS key is
# stored anywhere.
# ---------------------------------------------------------------------------

# Trusts tokens issued by this tenant's Entra ID for one audience only.
# No thumbprint_list: IAM checks Microsoft's certificate against its own
# trusted CAs.
resource "aws_iam_openid_connect_provider" "entra" {
  url            = local.entra_issuer_url
  client_id_list = [local.azure.aws_federation_audience]
}

locals {
  # Prefix of the trust policy's condition keys (sts.windows.net/<tenant>/),
  # taken from the provider IAM actually created, so it always matches it.
  entra_provider_key = element(split("oidc-provider/", aws_iam_openid_connect_provider.entra.arn), 1)
}

# Only a token from that provider, for our audience, whose subject is the
# API's managed identity (id-cloudshop-api) can assume the role.
data "aws_iam_policy_document" "api_trust" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]

    principals {
      type        = "Federated"
      identifiers = [aws_iam_openid_connect_provider.entra.arn]
    }

    condition {
      test     = "StringEquals"
      variable = "${local.entra_provider_key}:aud"
      values   = [local.azure.aws_federation_audience]
    }

    condition {
      test     = "StringEquals"
      variable = "${local.entra_provider_key}:sub"
      values   = [local.azure.api_identity_principal_id]
    }
  }
}

resource "aws_iam_role" "api" {
  name                 = local.api_role_name
  description          = "Assumed by the cloudshop API (Azure managed identity) through Entra federation"
  assume_role_policy   = data.aws_iam_policy_document.api_trust.json
  permissions_boundary = var.app_permissions_boundary_arn
  max_session_duration = 3600
}

# Least privilege: write orders, read receipts, nothing else. No s3:ListBucket,
# so a GetObject on a missing key is denied (403), not "not found".
data "aws_iam_policy_document" "api_files" {
  statement {
    sid       = "WriteOrders"
    actions   = ["s3:PutObject"]
    resources = ["${aws_s3_bucket.files.arn}/orders/*"]
  }

  statement {
    sid       = "ReadReceipts"
    actions   = ["s3:GetObject"]
    resources = ["${aws_s3_bucket.files.arn}/receipts/*"]
  }
}

resource "aws_iam_role_policy" "api_files" {
  name   = "orders-write-receipts-read"
  role   = aws_iam_role.api.id
  policy = data.aws_iam_policy_document.api_files.json
}
