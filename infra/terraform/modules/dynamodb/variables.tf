variable "table_names" {
  description = "Table names keyed by logical role: the eight operational tables of the core configuration (dynamodb.*Table) plus analytics, the serving table of docs/storage.md section 4. Decided once in environments/<env>/naming.tf."
  type        = map(string)

  validation {
    condition = toset(keys(var.table_names)) == toset([
      "run_ledger", "entity_link_cache", "query_session", "evidence_bundle",
      "artifact_registry", "query_job", "idempotency", "evidence_index", "analytics",
    ])
    error_message = "table_names must have exactly the eight operational table roles plus analytics."
  }
}

variable "kms_key_arn" {
  description = "ARN of the environment customer-managed KMS key; every table is encrypted with it."
  type        = string
}

variable "point_in_time_recovery_tables" {
  description = "Table roles with point-in-time recovery enabled."
  type        = list(string)
  # Default: the three AUDIT tables only (run_ledger, evidence_bundle,
  # artifact_registry). They are the record of what ran, which evidence was
  # given and which artifact each run wrote; they carry no time-to-live
  # (docs/storage.md section 4) and cannot be rebuilt from other stores.
  # Every other table is rebuildable or short-lived: the entity-link cache is
  # recomputed by entity resolution, sessions, jobs and idempotency keys
  # expire by design, the evidence index points into the bundles, and the
  # analytics serving table is reloaded from the curated Spark outputs.
  # PITR is billed per GB-month of table size (UNVERIFIED price, about USD
  # 0.20 per GB-month); at course scale (well under 1 GB) it is cents.
  default = ["run_ledger", "evidence_bundle", "artifact_registry"]

  validation {
    condition = alltrue([for t in var.point_in_time_recovery_tables : contains([
      "run_ledger", "entity_link_cache", "query_session", "evidence_bundle",
      "artifact_registry", "query_job", "idempotency", "evidence_index", "analytics",
    ], t)])
    error_message = "point_in_time_recovery_tables must name table roles."
  }
}

variable "deletion_protection" {
  description = "DynamoDB deletion protection on every table. The ephemeral course environment turns it off only in cleanup_mode."
  type        = bool
  # Default true: a table cannot be deleted (by Terraform or the console)
  # until this is applied as false first, a deliberate two-step cleanup.
  default = true
}

variable "on_demand_max_read_request_units" {
  description = "Upper bound on read request units per second for each on-demand table."
  type        = number
  # Default 100 per table (repair 1, C5-4; was 1000): the course load is one
  # runtime task and one loader at a time, and the serving loader reads
  # before it writes, so 100 RRU/s per table is ample (ASSUMPTION; no load
  # has been measured). Runaway ceiling: 100 RRU/s is 0.36 million RRU per
  # hour, about USD 0.045 per hour per table at about USD 0.125 per million
  # RRU (UNVERIFIED on-demand price). Throttled requests are retried by the
  # storage adapters' retry policy (docs/storage.md section 7.2). Raising it
  # needs the human's approval with a cost estimate.
  default = 100

  validation {
    condition     = var.on_demand_max_read_request_units >= 1 && var.on_demand_max_read_request_units <= 40000
    error_message = "on_demand_max_read_request_units must be 1 to 40000."
  }
}

variable "on_demand_max_write_request_units" {
  description = "Upper bound on write request units per second for each on-demand table."
  type        = number
  # Default 100 per table (repair 1, C5-4; was 1000): the bounded
  # 100,000-work run loads in the order of 10^5 serving items; at 100 WRU/s
  # that is about 17 minutes per table for items of at most 1 KB (ASSUMED
  # item size; 2 KB items take about 33 minutes). A runaway loop is capped at
  # 0.36 million WRU per hour, about USD 0.225 per hour per table at about
  # USD 0.625 per million WRU (UNVERIFIED on-demand price). With reads, one
  # table at both ceilings is about USD 0.27 per hour, all nine about USD
  # 2.43 per hour (was about USD 2.70 and 24.30 at 1000).
  default = 100

  validation {
    condition     = var.on_demand_max_write_request_units >= 1 && var.on_demand_max_write_request_units <= 40000
    error_message = "on_demand_max_write_request_units must be 1 to 40000."
  }
}
