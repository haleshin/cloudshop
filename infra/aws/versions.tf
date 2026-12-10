terraform {
  required_version = ">= 1.11"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }

  # The bucket comes from -backend-config. use_lockfile writes app/aws.tfstate.tflock
  # next to the state (S3-native locking, no DynamoDB table).
  backend "s3" {
    key          = "app/aws.tfstate"
    region       = "eu-central-1"
    use_lockfile = true
  }
}

provider "aws" {
  region = "eu-central-1"

  # Applied to every resource in this stack that supports tags.
  default_tags {
    tags = {
      project     = "cloudshop"
      environment = "prod"
      owner       = "ozan"
      course      = "cse415"
      managed-by  = "terraform"
    }
  }
}
