terraform {
  # 1.11+ for S3 native state locking (use_lockfile), used by infra/aws.
  required_version = ">= 1.11.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }

  # No backend block: this stack creates the state bucket, so its own state
  # stays on the laptop (gitignored). See docs/step-1-foundation.md.
}

provider "aws" {
  region = var.region

  default_tags {
    tags = {
      project     = var.name
      environment = "prod"
      owner       = var.owner
      course      = "cse415"
      managed-by  = "terraform-bootstrap"
    }
  }
}
