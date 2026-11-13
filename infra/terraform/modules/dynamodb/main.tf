# DynamoDB (spec module 6): the eight operational tables of the core
# configuration (config version 3) and the analytics serving table.
#
# Key and time-to-live contract (docs/storage.md sections 3.3, 3.4 and 4;
# modules/core/.../model/Operational.scala lines 105 to 188 as cited there):
#   - Operational tables store keys in attributes "pk" (S) and, only where the
#     design has a sort key, "sk" (S).
#   - Sort key present: RUN_LEDGER, ENTITY_LINK_CACHE, ARTIFACT_REGISTRY,
#     EVIDENCE_INDEX. No sort key: QUERY_SESSION, EVIDENCE_BUNDLE, QUERY_JOB,
#     IDEMPOTENCY.
#   - Time-to-live attribute "expiresAt" (N). Enabled on ENTITY_LINK_CACHE,
#     QUERY_SESSION, QUERY_JOB, EVIDENCE_INDEX (permitted: an item without the
#     attribute never expires) and IDEMPOTENCY (REQUIRED by the adapter on
#     every item). NEVER on RUN_LEDGER, EVIDENCE_BUNDLE, ARTIFACT_REGISTRY (the
#     audit tables) or the analytics serving table.
#   - Analytics serving table: partition "recordKey" (S), sort "windowId" (S)
#     (attribute names from the Phase 6 manifest, docs/storage.md section 4).
#
# No secondary index: every access pattern in docs/storage.md section 4 is a
# point read or a single-partition query on the primary key.
#
# Capacity: ON-DEMAND (PAY_PER_REQUEST) for every table. Justification: the
# load is short bursts (a bounded pipeline run, a demo session) separated by
# idle days. Provisioned capacity bills every hour even when idle, and
# autoscaling reacts in minutes, too slow for a burst loader. On-demand bills
# only requests, so an idle environment costs storage only. The burst is
# bounded by on_demand_throughput (variables.tf), so a runaway loop has a
# known hourly ceiling.

locals {
  ttl_attribute = "expiresAt"

  tables = {
    run_ledger        = { partition = "pk", sort = "sk", ttl = false }
    entity_link_cache = { partition = "pk", sort = "sk", ttl = true }
    query_session     = { partition = "pk", sort = null, ttl = true }
    evidence_bundle   = { partition = "pk", sort = null, ttl = false }
    artifact_registry = { partition = "pk", sort = "sk", ttl = false }
    query_job         = { partition = "pk", sort = null, ttl = true }
    idempotency       = { partition = "pk", sort = null, ttl = true } # REQUIRED
    evidence_index    = { partition = "pk", sort = "sk", ttl = true }
    analytics         = { partition = "recordKey", sort = "windowId", ttl = false }
  }

  # Audit tables must never get a time-to-live; this list is checked below.
  never_ttl = ["run_ledger", "evidence_bundle", "artifact_registry", "analytics"]
}

resource "aws_dynamodb_table" "this" {
  for_each = local.tables

  name         = var.table_names[each.key]
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = each.value.partition
  range_key    = each.value.sort

  attribute {
    name = each.value.partition
    type = "S"
  }

  dynamic "attribute" {
    for_each = each.value.sort == null ? [] : [each.value.sort]
    content {
      name = attribute.value
      type = "S"
    }
  }

  on_demand_throughput {
    max_read_request_units  = var.on_demand_max_read_request_units
    max_write_request_units = var.on_demand_max_write_request_units
  }

  server_side_encryption {
    enabled     = true
    kms_key_arn = var.kms_key_arn
  }

  point_in_time_recovery {
    enabled = contains(var.point_in_time_recovery_tables, each.key)
  }

  dynamic "ttl" {
    for_each = each.value.ttl ? [local.ttl_attribute] : []
    content {
      attribute_name = ttl.value
      enabled        = true
    }
  }

  deletion_protection_enabled = var.deletion_protection

  tags = { Name = var.table_names[each.key], TableRole = each.key }

  # Lifecycle decision (stateful): no prevent_destroy (a variable is not
  # allowed in a lifecycle block and the course environment must be
  # removable). Deletion protection is the safeguard: a destroy fails until a
  # separate apply turns it off (cleanup_mode in the course root). A change of
  # name, hash_key or range_key REPLACES the table and loses its items; the
  # keys above are the storage contract and must not change without a
  # storage-engineer change. The persistent variant adds prevent_destroy and
  # PITR on every table.

  lifecycle {
    precondition {
      condition     = !(each.value.ttl && contains(local.never_ttl, each.key))
      error_message = "The audit and serving tables must never have a time-to-live (docs/storage.md section 4)."
    }
  }
}
