# Secrets Manager RECORDS for the two external API keys and the services
# query token (three records), created WITHOUT a value. There is deliberately no aws_secretsmanager_secret_version resource:
# a value in Terraform would be stored in plan files and state. The human
# architect puts each value in after apply, outside agent sessions, with the
# console or `aws secretsmanager put-secret-value`, typing the value
# interactively (never in a file, prompt or shell history).
#
# Consumers reference the secrets by ARN only. The ECS task execution role
# injects them into the container at start (ECS task definition "secrets");
# no runtime role can call GetSecretValue.
#
# Cost: USD 0.40 per secret-month, prorated (UNVERIFIED list price), so about
# USD 1.20 per month for the three records (two API keys and, since step a3,
# the services query token).
# Rotation: not configured. These are vendor-issued API keys; rotation is a
# manual step at the vendor console followed by a new secret version.

locals {
  api_key_secrets = {
    anthropic = {
      name        = "${var.name_prefix}/anthropic-api-key"
      description = "Anthropic API key for answer synthesis (Claude Haiku 4.5). Value set by the human, never by Terraform."
    }
    voyage = {
      name        = "${var.name_prefix}/voyage-api-key"
      description = "Voyage AI API key for embeddings (voyage-4-lite, 256 dimensions). Value set by the human, never by Terraform."
    }
    # Step a3: the services process refuses to start without a bearer token
    # in SC_API_QUERY_TOKEN or SC_API_READ_TOKEN (docs/services.md section 7).
    # One record for the query token (it also grants read). The ECS task
    # definition injects it by ARN through the execution role, which is
    # granted every record of this map.
    services_query_token = {
      name        = "${var.name_prefix}/services-query-token"
      description = "Bearer token for the services query scope (SC_API_QUERY_TOKEN, 32-512 b64token characters). Value set by the human, never by Terraform."
    }
  }
}

resource "aws_secretsmanager_secret" "api_key" {
  for_each = local.api_key_secrets

  name                    = each.value.name
  description             = each.value.description
  kms_key_id              = aws_kms_key.env.arn
  recovery_window_in_days = var.secret_recovery_window_days

  # Lifecycle decision (stateful): a destroy schedules deletion with a
  # recovery window (default 7 days) so a mistaken cleanup can be undone.
  # Consequence (S3-4, ASSUMED AWS behaviour): a new apply inside that window
  # fails on CreateSecret, because the name is still scheduled for deletion.
  # Either wait out the window, or the human restores each record
  # (`aws secretsmanager restore-secret`) and imports it into state
  # (`terraform import`) before the apply (README, "Cleanup mode").
  # No prevent_destroy in the ephemeral environment; the persistent variant
  # sets prevent_destroy = true and a 30-day window.
}
