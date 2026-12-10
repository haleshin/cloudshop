# ---------------------------------------------------------------------------
# GitHub Actions -> AWS without stored keys (Week 12, OIDC).
#
#   <name>-github-plan   : pull_request jobs              -> read-only
#   <name>-github-deploy : jobs in the "prod" environment -> can deploy the app
#
# Roles the app itself needs (Lambda role, the role the Azure API assumes) are
# created later by infra/aws and must be named "<name>-app-*" and carry the
# permissions boundary below. That boundary is what stops the deploy role from
# creating an all-powerful role and escalating through it.
# ---------------------------------------------------------------------------

locals {
  github_issuer_host = "token.actions.githubusercontent.com"

  # GitHub's OIDC subject: repositories created after 15 July 2026 use the
  # immutable format repo:OWNER@OWNER_ID/REPO@REPO_ID:..., older ones repo:OWNER/REPO:...
  github_repo_path = (
    var.github_owner_id == null
    ? "${var.github_owner}/${var.github_repo}"
    : "${var.github_owner}@${var.github_owner_id}/${var.github_repo}@${var.github_repo_id}"
  )
  github_subject_pr  = "repo:${local.github_repo_path}:pull_request"
  github_subject_env = "repo:${local.github_repo_path}:environment:${var.github_environment}"

  app_role_arn_pattern = "arn:aws:iam::${local.account_id}:role/${var.name}-app-*"
  github_oidc_provider_arn = (
    var.create_github_oidc_provider
    ? aws_iam_openid_connect_provider.github[0].arn
    : data.aws_iam_openid_connect_provider.github[0].arn
  )
}

resource "aws_iam_openid_connect_provider" "github" {
  count          = var.create_github_oidc_provider ? 1 : 0
  url            = "https://${local.github_issuer_host}"
  client_id_list = ["sts.amazonaws.com"]
  # AWS validates GitHub's certificate through its own trusted CAs and ignores
  # these values; they are kept only for compatibility with older tooling.
  thumbprint_list = [
    "6938fd4d98bab03faadb97b34396831e3780aea1",
    "1c58a3a8518e8759bf075b76b750d4f2df264fcd",
  ]
}

data "aws_iam_openid_connect_provider" "github" {
  count = var.create_github_oidc_provider ? 0 : 1
  url   = "https://${local.github_issuer_host}"
}

# --------------------------- plan role -------------------------------------

data "aws_iam_policy_document" "gh_plan_trust" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]

    principals {
      type        = "Federated"
      identifiers = [local.github_oidc_provider_arn]
    }

    condition {
      test     = "StringEquals"
      variable = "${local.github_issuer_host}:aud"
      values   = ["sts.amazonaws.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "${local.github_issuer_host}:sub"
      values   = [local.github_subject_pr]
    }
  }
}

resource "aws_iam_role" "gh_plan" {
  name                 = "${var.name}-github-plan"
  description          = "terraform plan from GitHub pull requests (read-only)"
  assume_role_policy   = data.aws_iam_policy_document.gh_plan_trust.json
  max_session_duration = 3600
}

resource "aws_iam_role_policy_attachment" "gh_plan_readonly" {
  role       = aws_iam_role.gh_plan.name
  policy_arn = "arn:aws:iam::aws:policy/ReadOnlyAccess"
}

data "aws_iam_policy_document" "gh_plan_extra" {
  statement {
    sid       = "ReadState"
    actions   = ["s3:ListBucket"]
    resources = [aws_s3_bucket.tfstate.arn]
  }

  statement {
    sid       = "ReadStateObjects"
    actions   = ["s3:GetObject"]
    resources = ["${aws_s3_bucket.tfstate.arn}/*"]
  }

  # plan takes the state lock too, but may only touch the lock files, never the state itself.
  statement {
    sid       = "WriteLockFilesOnly"
    actions   = ["s3:PutObject", "s3:DeleteObject"]
    resources = ["${aws_s3_bucket.tfstate.arn}/*.tflock"]
  }

  # Refreshing aws_secretsmanager_secret_version reads the value; ReadOnlyAccess does not include it.
  statement {
    sid       = "ReadProjectSecrets"
    actions   = ["secretsmanager:GetSecretValue"]
    resources = ["arn:aws:secretsmanager:${var.region}:${local.account_id}:secret:${var.name}-*"]
  }
}

resource "aws_iam_role_policy" "gh_plan_extra" {
  name   = "terraform-plan-extras"
  role   = aws_iam_role.gh_plan.id
  policy = data.aws_iam_policy_document.gh_plan_extra.json
}

# --------------------------- deploy role -----------------------------------

data "aws_iam_policy_document" "gh_deploy_trust" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]

    principals {
      type        = "Federated"
      identifiers = [local.github_oidc_provider_arn]
    }

    condition {
      test     = "StringEquals"
      variable = "${local.github_issuer_host}:aud"
      values   = ["sts.amazonaws.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "${local.github_issuer_host}:sub"
      values   = [local.github_subject_env]
    }
  }
}

resource "aws_iam_role" "gh_deploy" {
  name                 = "${var.name}-github-deploy"
  description          = "terraform apply and deployments from the GitHub prod environment"
  assume_role_policy   = data.aws_iam_policy_document.gh_deploy_trust.json
  max_session_duration = 3600
}

# PowerUserAccess = everything except IAM, Organizations and Account management.
resource "aws_iam_role_policy_attachment" "gh_deploy_poweruser" {
  role       = aws_iam_role.gh_deploy.name
  policy_arn = "arn:aws:iam::aws:policy/PowerUserAccess"
}

data "aws_iam_policy_document" "gh_deploy_iam" {
  # Create or change permissions of app roles only if they carry the boundary.
  statement {
    sid = "AppRolesOnlyWithBoundary"
    actions = [
      "iam:AttachRolePolicy",
      "iam:CreateRole",
      "iam:DeleteRolePolicy",
      "iam:DetachRolePolicy",
      "iam:PutRolePermissionsBoundary",
      "iam:PutRolePolicy",
    ]
    resources = [local.app_role_arn_pattern]

    condition {
      test     = "StringEquals"
      variable = "iam:PermissionsBoundary"
      values   = [aws_iam_policy.app_boundary.arn]
    }
  }

  statement {
    sid = "ManageAppRoles"
    actions = [
      "iam:DeleteRole",
      "iam:GetRole",
      "iam:GetRolePolicy",
      "iam:ListAttachedRolePolicies",
      "iam:ListInstanceProfilesForRole",
      "iam:ListRolePolicies",
      "iam:ListRoleTags",
      "iam:TagRole",
      "iam:UntagRole",
      "iam:UpdateAssumeRolePolicy",
      "iam:UpdateRole",
      "iam:UpdateRoleDescription",
    ]
    resources = [local.app_role_arn_pattern]
  }

  statement {
    sid       = "PassAppRolesToLambdaOnly"
    actions   = ["iam:PassRole"]
    resources = [local.app_role_arn_pattern]

    condition {
      test     = "StringEquals"
      variable = "iam:PassedToService"
      values   = ["lambda.amazonaws.com"]
    }
  }

  # infra/aws trusts Entra ID (the Azure API's managed identity) through an OIDC provider.
  statement {
    sid = "ManageEntraOidcProvider"
    actions = [
      "iam:AddClientIDToOpenIDConnectProvider",
      "iam:CreateOpenIDConnectProvider",
      "iam:DeleteOpenIDConnectProvider",
      "iam:GetOpenIDConnectProvider",
      "iam:ListOpenIDConnectProviderTags",
      "iam:RemoveClientIDFromOpenIDConnectProvider",
      "iam:TagOpenIDConnectProvider",
      "iam:UntagOpenIDConnectProvider",
      "iam:UpdateOpenIDConnectProviderThumbprint",
    ]
    resources = ["arn:aws:iam::${local.account_id}:oidc-provider/sts.windows.net/*"]
  }

  statement {
    sid = "ReadIamMetadata"
    actions = [
      "iam:GetPolicy",
      "iam:GetPolicyVersion",
      "iam:ListPolicyVersions",
    ]
    resources = [
      "arn:aws:iam::aws:policy/*",                             # AWS managed policies
      "arn:aws:iam::${local.account_id}:policy/${var.name}-*", # our own, e.g. the boundary
    ]
  }

  # ListOpenIDConnectProviders has no resource type: "*" is the only valid value.
  statement {
    sid       = "ListOidcProviders"
    actions   = ["iam:ListOpenIDConnectProviders"]
    resources = ["*"]
  }

  statement {
    sid       = "NeverRemoveTheBoundary"
    effect    = "Deny"
    actions   = ["iam:DeleteRolePermissionsBoundary"]
    resources = ["*"]
  }
}

resource "aws_iam_role_policy" "gh_deploy_iam" {
  name   = "manage-app-roles-with-boundary"
  role   = aws_iam_role.gh_deploy.id
  policy = data.aws_iam_policy_document.gh_deploy_iam.json
}

# ------------------- permissions boundary for app roles --------------------
# The most any "<name>-app-*" role can ever do, whatever policy is attached to it.

data "aws_iam_policy_document" "app_boundary" {
  statement {
    sid     = "AppFiles"
    actions = ["s3:*"]
    resources = [
      "arn:aws:s3:::${var.name}-app-*",
      "arn:aws:s3:::${var.name}-app-*/*",
    ]
  }

  statement {
    sid       = "ProjectSecrets"
    actions   = ["secretsmanager:DescribeSecret", "secretsmanager:GetSecretValue"]
    resources = ["arn:aws:secretsmanager:${var.region}:${local.account_id}:secret:${var.name}-*"]
  }

  statement {
    sid = "ProjectQueues"
    actions = [
      "sqs:DeleteMessage",
      "sqs:GetQueueAttributes",
      "sqs:ReceiveMessage",
      "sqs:SendMessage",
    ]
    resources = ["arn:aws:sqs:${var.region}:${local.account_id}:${var.name}-*"]
  }

  statement {
    sid = "OwnLambdaLogs"
    actions = [
      "logs:CreateLogGroup",
      "logs:CreateLogStream",
      "logs:PutLogEvents",
    ]
    resources = [
      "arn:aws:logs:${var.region}:${local.account_id}:log-group:/aws/lambda/${var.name}-*",
      "arn:aws:logs:${var.region}:${local.account_id}:log-group:/aws/lambda/${var.name}-*:*",
    ]
  }

  # These actions have no resource type: "*" is the only valid value.
  statement {
    sid = "MetricsTraces"
    actions = [
      "cloudwatch:PutMetricData",
      "xray:PutTelemetryRecords",
      "xray:PutTraceSegments",
    ]
    resources = ["*"]
  }
}

resource "aws_iam_policy" "app_boundary" {
  name        = "${var.name}-app-boundary"
  description = "Permissions boundary for every ${var.name}-app-* role created by the pipeline"
  policy      = data.aws_iam_policy_document.app_boundary.json
}
